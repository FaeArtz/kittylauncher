package art.faeartz.kittylauncher.cats

import art.faeartz.kittylauncher.ui.tr
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** Gleicht die Katzen mit einer Datei in der Nextcloud ab. Ohne Verbindung passiert nichts, auch kein Netzzugriff. */
class CatShare(context: Context, private val cats: Cats) {
    data class Account(val server: String, val login: String, val password: String, val user: String, val name: String)
    data class State(val account: Account? = null, val waiting: Boolean = false, val message: String? = null)

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Liegt nur im privaten Speicher der App, Backups sind aus; gespeichert wird ein eigenes App-Passwort, nie das echte
    private val sp = context.getSharedPreferences("cat-share", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State(load()))
    val state: StateFlow<State> = _state
    val account: Account? get() = _state.value.account
    private val lock = Mutex()
    private var login: Job? = null
    private var pending: Job? = null

    private fun load(): Account? {
        fun s(k: String) = sp.getString(k, null)
        return Account(s("server") ?: return null, s("login") ?: return null, s("password") ?: return null, s("user") ?: return null, s("name") ?: return null)
    }

    private fun say(m: String?) = _state.update { it.copy(message = m) }
    private fun cloud(a: Account) = Nextcloud(a.server, a.login, a.password, a.user)

    fun login(address: String, open: (String) -> Unit) {
        val server = Nextcloud.address(address) ?: return say(tr("that is not an https address"))
        login?.cancel()
        _state.update { it.copy(waiting = true, message = null) }
        login = scope.launch {
            try {
                val l = runInterruptible { Nextcloud.startLogin(server) }
                check(l.url.startsWith("https://") && l.endpoint.startsWith("https://")) { tr("the nextcloud gave an address without https") }
                kotlinx.coroutines.withContext(Dispatchers.Main) { open(l.url) }
                // Der Zugang gilt 20 Minuten; Netzaussetzer beim App-Wechsel sind normal
                var got: Nextcloud.Companion.Account? = null
                for (i in 0 until 600) {
                    delay(2_000)
                    got = try { runInterruptible { Nextcloud.poll(l) } } catch (e: IOException) { null }
                    if (got != null) break
                }
                val acc = got ?: error(tr("the login has expired"))
                check(acc.server.startsWith("https://")) { tr("the nextcloud gave an address without https") }
                val (user, name) = again { Nextcloud.user(acc) }
                val a = Account(acc.server, acc.login, acc.password, user, name)
                lock.withLock {
                    // Gibt es dort schon Katzen, tritt dieses Handy bei
                    again { cloud(a).read(FILE) }?.let { r -> val there = Shared.decode(r.text); cats.edit { Shared.adopt(it, there) } }
                    sp.edit().putString("server", a.server).putString("login", a.login).putString("password", a.password).putString("user", a.user).putString("name", a.name).apply()
                    _state.update { State(a) }
                }
                sync()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "login", e)
                _state.update { it.copy(waiting = false, message = why(e)) }
            }
        }
    }

    fun cancelLogin() {
        login?.cancel()
        _state.update { it.copy(waiting = false, message = null) }
    }

    fun disconnect() {
        val a = account ?: return
        sp.edit().clear().apply()
        _state.value = State(message = tr("disconnected, the cats stay on this phone"))
        scope.launch { runCatching { cloud(a).logout() } }
    }

    fun shareWith(user: String) {
        val a = account ?: return
        scope.launch {
            sync()
            try {
                runInterruptible { cloud(a).share(FILE, user) }
                say(tr("shared with {}. now connect the other phone.", user))
            } catch (e: Exception) { say(why(e)) }
        }
    }

    /** Kurz nach einer Änderung; mehrere schnell hintereinander (malen) werden eine. */
    fun soon() {
        if (account == null) return
        pending?.cancel()
        pending = scope.launch { delay(1_500); scope.launch { sync() } }
    }

    fun now(quiet: Boolean = false) {
        if (account == null) return
        if (!quiet) say("syncing …")
        scope.launch { sync(quiet) }
    }

    /** Holen, zusammenführen, zurückschreiben, wenn sich etwas unterscheidet. Schreibt das andere Handy dazwischen, von vorn. */
    suspend fun sync(quiet: Boolean = true) = lock.withLock {
        val a = account ?: return@withLock
        val cloud = cloud(a)
        try {
            var done = false
            for (i in 0 until 5) {
                val remote = runInterruptible { cloud.read(FILE) }
                val there = remote?.let { Shared.decode(it.text) }.orEmpty()
                // Wer inzwischen getrennt hat, bekommt nichts mehr eingetragen
                if (account != a) return@withLock
                var merged = there
                cats.edit { s ->
                    merged = Shared.merge(Shared.items(s), there, System.currentTimeMillis())
                    Shared.apply(s, merged)
                }
                if (merged == there || runInterruptible { cloud.write(FILE, Shared.encode(merged), remote?.etag) }) { done = true; break }
                delay(300L * (i + 1))
            }
            cats.sync()
            if (!done) say(tr("busy right now, trying again soon"))
            else if (!quiet || _state.value.message?.startsWith(OOPS) == true) say("synced")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "sync: $e")
            say(why(e))
        }
    }

    /** Das App-Passwort gibt Nextcloud nur einmal heraus: ein Netzaussetzer gleich danach darf es nicht verlieren. */
    private suspend fun <T> again(f: () -> T): T {
        for (i in 1..4) try { return runInterruptible { f() } } catch (e: IOException) { delay(1_500L * i) }
        return runInterruptible { f() }
    }

    private fun why(e: Exception) = OOPS + when (e) {
        is Nextcloud.Http, is IllegalStateException -> e.message
        is IOException -> tr("can't reach the nextcloud, your entries will follow later")
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        private const val TAG = "cats"
        private const val OOPS = "✗ "
        const val FILE = "kittylauncher-cats.json"
    }
}
