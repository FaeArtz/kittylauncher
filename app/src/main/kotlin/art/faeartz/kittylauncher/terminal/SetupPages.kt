package art.faeartz.kittylauncher.terminal

import art.faeartz.kittylauncher.ui.tr
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import art.faeartz.kittylauncher.linux.PackageGroup
import art.faeartz.kittylauncher.linux.Packages
import art.faeartz.kittylauncher.linux.SetupChoice
import art.faeartz.kittylauncher.linux.Sudo
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.OutlineButton
import art.faeartz.kittylauncher.ui.PackagePicker
import art.faeartz.kittylauncher.ui.Palette

/**
 * Vor der Installation: erst Benutzer und sudo, dann Pakete. Nichts ist vorausgewählt;
 * fest dabei ist nur das nackte Arch (Schlüssel, Mirrors, Update).
 */
@Composable
fun SetupChooser(groups: List<PackageGroup>, initial: SetupChoice, taken: Set<String> = emptySet(), onBack: (() -> Unit)?, onStart: (SetupChoice) -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    var asUser by remember { mutableStateOf(initial.user != null) }
    var name by remember { mutableStateOf(initial.user ?: "") }
    var sudo by remember { mutableStateOf(initial.sudo) }
    var pw by remember { mutableStateOf(initial.password) }
    var pw2 by remember { mutableStateOf(initial.password) }
    var packages by remember { mutableStateOf(initial.packages) }
    val choice = SetupChoice(user = if (asUser) name.trim() else null, sudo = sudo, password = pw, packages = packages)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (page == 0) {
            Text(tr("who works in linux?"), color = Palette.foreground, fontFamily = Mono, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            Radio("root", tr("everything as root. yay/paru run through a hidden build user"), !asUser) { asUser = false }
            Radio(tr("own user"), tr("like a normal arch: home in /home/<name>, root only through sudo"), asUser) { asUser = true }
            if (asUser) {
                Field(tr("name"), name, onChange = { name = it.lowercase() })
                Text("sudo", color = Palette.pink, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp))
                Radio(tr("without a password"), tr("your screen lock already protects the phone"), sudo == Sudo.NOPASS) { sudo = Sudo.NOPASS }
                Radio(tr("with a password"), tr("like on a pc. the password stays inside linux, the app does not store it"), sudo == Sudo.PASS) { sudo = Sudo.PASS }
                Radio(tr("no sudo"), tr("the user can't install anything"), sudo == Sudo.NONE) { sudo = Sudo.NONE }
                if (sudo == Sudo.PASS) {
                    Field(tr("password"), pw, secret = true, onChange = { pw = it })
                    Field(tr("again"), pw2, secret = true, onChange = { pw2 = it })
                }
            }
            val problem = choice.problem(pw2, taken)
            if (problem != null) Text(problem, color = if (problem == SetupChoice.EMPTY_NAME) Palette.dim else Palette.hotPink,
                fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onBack != null) OutlineButton(tr("back"), Palette.dim) { onBack() }
                if (problem == null) OutlineButton(tr("next")) { page = 1 }
            }
        } else {
            Text(tr("what should come with it?"), color = Palette.foreground, fontFamily = Mono, fontSize = 16.sp)
            Text(tr("nothing is preselected. you can do all of this later in the settings or with pacman."),
                color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
            PackagePicker(groups, packages) { packages = it }
            Spacer(Modifier.height(16.dp))
            val extra = if (choice.extraPackages.isNotEmpty()) " + sudo" else ""
            val mb = Packages.upToMb(packages, groups)
            Text(
                if (packages.isEmpty()) tr("just the base system{}", extra) else tr("plus up to about {} MB{}", mb, extra),
                color = Palette.dim, fontFamily = Mono, fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(tr("back"), Palette.dim) { page = 0 }
                OutlineButton(tr("install")) { onStart(choice) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Radio(label: String, hint: String, selected: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(vertical = 8.dp)) {
        Text(if (selected) "● " else "○ ", color = Palette.pink, fontFamily = Mono, fontSize = 15.sp)
        Column {
            Text(label, color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp)
            Text(hint, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        }
    }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("$label: ", color = Palette.dim, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.width(110.dp))
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = TextStyle(color = Palette.foreground, fontFamily = Mono, fontSize = 15.sp),
            cursorBrush = SolidColor(Palette.pink),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii, autoCorrectEnabled = false),
            modifier = Modifier.weight(1f)
                .border(1.dp, Palette.surfaceHigh, androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}
