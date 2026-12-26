package art.faeartz.kittylauncher.apps

import android.content.pm.ApplicationInfo

/**
 * Welche Gruppe eine Android-App bekommt. ApplicationInfo.category allein taugt nicht: viele Apps melden keine,
 * Browser gelten als "social", Banken als "productivity". Darum der Reihe nach: bekannte Apps, Spiele, was die App
 * laut Android kann (Browser, Mail, Galerie …), Wörter im Paketnamen, erst dann Androids Kategorie.
 */
object AndroidGroups {
    /** Intent-Kategorien, mit denen Apps ihre Aufgabe melden → Gruppe; die erste passende gilt. */
    val ROLES = listOf(
        "android.intent.category.APP_BROWSER" to Group.Internet,
        "android.intent.category.APP_EMAIL" to Group.Communication,
        "android.intent.category.APP_MESSAGING" to Group.Communication,
        "android.intent.category.APP_CONTACTS" to Group.Communication,
        "android.intent.category.APP_MUSIC" to Group.Media,
        "android.intent.category.APP_GALLERY" to Group.Graphics,
        "android.intent.category.APP_MAPS" to Group.Navigation,
        "android.intent.category.APP_CALENDAR" to Group.Office,
        "android.intent.category.APP_CALCULATOR" to Group.Tools,
        "android.intent.category.APP_FILES" to Group.Tools,
        "android.intent.category.APP_MARKET" to Group.System,
    )

    fun of(pkg: String, category: Int, role: Group? = null): Group =
        known(pkg)
            ?: Group.Games.takeIf { category == ApplicationInfo.CATEGORY_GAME }
            ?: role
            ?: byWord(pkg)
            ?: byCategory(category)
            ?: Group.Tools.takeIf { VENDORS.any { v -> under(pkg, v) } }
            ?: Group.Other

    private fun under(pkg: String, prefix: String) = pkg == prefix || pkg.startsWith("$prefix.")

    /** Der längste passende Eintrag gewinnt: com.google.android.apps.docs vor com.google. */
    private fun known(pkg: String): Group? {
        var p = pkg
        while (true) {
            KNOWN[p]?.let { return it }
            p = p.substringBeforeLast('.', "").ifEmpty { return null }
        }
    }

    private fun byWord(pkg: String): Group? {
        val parts = pkg.lowercase().split('.', '_', '-')
        return WORDS.firstOrNull { (words, _) -> words.any { w -> if (w.startsWith("=")) w.drop(1) in parts else parts.any { w in it } } }?.second
    }

    private fun byCategory(category: Int): Group? = when (category) {
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> Group.Media
        ApplicationInfo.CATEGORY_IMAGE -> Group.Graphics
        ApplicationInfo.CATEGORY_SOCIAL -> Group.Social
        ApplicationInfo.CATEGORY_NEWS -> Group.Internet
        ApplicationInfo.CATEGORY_MAPS -> Group.Navigation
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> Group.Tools // so nennt Android fast alles, auch Zubehör-Apps
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> Group.System
        else -> null
    }

    /** Vorinstalliertes der Hersteller, das sonst nirgends passt. */
    private val VENDORS = listOf("com.samsung.android", "com.sec.android", "com.google.android", "com.android", "com.miui", "com.xiaomi",
        "com.huawei", "com.oneplus", "com.coloros", "com.oppo", "com.motorola", "com.sonymobile", "com.nothing", "org.lineageos")

    /** Wörter in einem Teil des Paketnamens; "=" heißt: der ganze Teil. Genaueres zuerst. */
    private val WORDS = listOf(
        listOf("browser") to Group.Internet,
        listOf("messenger", "messaging", "=mail", "email", "=chat", "=sms", "dialer", "=contacts") to Group.Communication,
        listOf("apotheke", "pharmacy", "health", "selfcare", "fitness", "workout", "=medical", "=doctor", "krankenkasse", "=yoga") to Group.Health,
        listOf("bank", "sparkasse", "=wallet", "=finance", "=broker", "=crypto", "insurance", "versicherung") to Group.Money,
        listOf("=shop", "shopping", "=store", "supermarkt", "grocery", "recipe", "rezept", "restaurant", "=food", "delivery") to Group.Shopping,
        listOf("camera", "gallery", "photo", "drawing", "wallpaper") to Group.Graphics,
        listOf("music", "=radio", "podcast", "video", "audiobook", "=tv", "=player") to Group.Media,
        listOf("=maps", "navigation", "=transit", "=travel", "=flights", "=hotel", "airline", "=taxi") to Group.Navigation,
        listOf("=learn", "language", "dictionary", "=school", "=university") to Group.Education,
        listOf("=game", "=games") to Group.Games,
        listOf("calendar", "=notes", "=office", "=todo", "=pdf") to Group.Office,
        listOf("calculator", "=clock", "clockpackage", "weather", "wetter", "=vpn", "authenticator", "=myfiles", "filemanager", "keyboard", "inputmethod", "scanner", "flashlight", "recorder") to Group.Tools,
        listOf("settings", "launcher") to Group.System,
    )

    /** Verbreitete Apps, die Android oder ihr Paketname falsch einsortieren würde. Ein Eintrag gilt auch für alles darunter. */
    private val KNOWN: Map<String, Group> = mapOf(
        Group.Communication to """
            com.whatsapp com.whatsapp.w4b org.telegram.messenger org.thunderdog.challegram org.thoughtcrime.securesms ch.threema.app
            com.discord com.facebook.orca com.facebook.mlite com.viber.voip jp.naver.line.android com.tencent.mm com.kakao.talk
            com.skype.raider com.microsoft.teams com.slack us.zoom.videomeetings com.google.android.apps.tachyon com.google.android.apps.meetings
            im.vector.app io.element.android.x chat.simplex.app com.wire network.loki.messenger com.google.android.apps.messaging
            com.google.android.dialer com.google.android.contacts com.samsung.android.dialer com.samsung.android.app.contacts com.android.dialer com.android.contacts com.android.mms
            com.google.android.gm ch.protonmail.android net.thunderbird.android com.fsck.k9 com.microsoft.office.outlook com.yahoo.mobile.client.android.mail
            de.gmx.mobile.android.mail de.web.mobile.android.mail de.tutao.tutanota com.readdle.spark eu.faircode.email com.samsung.android.email
        """,
        Group.Social to """
            com.twitter.android xyz.blueskyweb.app org.joinmastodon.android com.keylesspalace.tusky com.instagram.android com.instagram.barcelona
            com.facebook.katana com.facebook.lite com.snapchat.android com.zhiliaoapp.musically com.ss.android.ugc com.reddit.frontpage com.tumblr com.pinterest
            com.linkedin.android com.bereal.ft com.vkontakte.android com.weibo com.quora.android com.caraproject.app com.patreon.android com.kofi
            com.deviantart.android.damobile com.ballistiq.artstation com.amino com.tinder com.bumble.app com.okcupid.okcupid co.hinge.app
            com.weareher.her com.grindrapp.android com.meetup com.nextdoor com.ninegag.android.app com.imgur.mobile
        """,
        Group.Internet to """
            com.android.chrome com.chrome.beta com.chrome.dev org.chromium.chrome org.mozilla.firefox org.mozilla.fenix org.mozilla.focus org.mozilla.klar
            com.vivaldi.browser com.brave.browser com.opera com.microsoft.emmx com.duckduckgo.mobile.android com.sec.android.app.sbrowser com.kiwibrowser.browser
            org.torproject.torbrowser com.ecosia.android com.startpage.app com.google.android.googlequicksearchbox com.google.android.apps.searchlite
            com.microsoft.bing com.google.android.apps.magazines flipboard.app com.feedly org.wikipedia com.dropbox.android com.google.android.apps.docs
            com.microsoft.skydrive com.nextcloud.client com.owncloud.android com.box.android mega.privacy.android.app me.proton.android.drive com.pcloud.pcloud
        """,
        Group.Ai to """
            com.openai.chatgpt com.anthropic.claude com.google.android.apps.bard com.microsoft.copilot ai.perplexity.app.android ai.mistral.chat
            com.deepseek.chat ai.x.grok ai.character.app com.poe.android com.huggingface.chat com.replika.app
        """,
        Group.Media to """
            com.spotify com.google.android.youtube com.google.android.apps.youtube com.google.android.videos app.revanced com.netflix.mediaclient com.amazon.avod
            com.amazon.mp3 com.audible.application com.disney.disneyplus com.crunchyroll.crunchyroid com.hbo com.wbd.stream com.hulu.plus com.plexapp.android
            org.jellyfin.mobile org.videolan.vlc org.xbmc.kodi tv.twitch.android.app com.soundcloud.android deezer.android.app com.apple.android.music com.aspiro.tidal
            com.bandcamp.android com.shazam.android au.com.shiftyjelly.pocketcasts de.danoeh.antennapod com.cider de.ard de.zdf de.br de.swr3 com.mubi com.viki.android
            de.rtli.tvnow de.prosiebensat1digital com.zattoo.player com.dazn com.waipu com.google.android.apps.chromecast.app
        """,
        Group.Games to """
            com.valvesoftware.android.steam com.vrchat com.playstation com.scee.psxandroid com.microsoft.xboxone com.nintendo com.epicgames com.roblox.client com.mojang
            com.supercell com.nianticlabs com.king com.ea com.miHoYo com.HoYoverse com.kurogame com.innersloth com.ubisoft org.ppsspp org.dolphinemu com.retroarch
        """,
        Group.Graphics to """
            com.google.android.apps.photos com.google.android.GoogleCamera com.sec.android.app.camera com.sec.android.gallery3d com.android.camera com.android.camera2
            jp.co.celsys.clipstudiopaint org.krita com.procreate net.sourceforge.opencamera com.adobe.lrmobile com.adobe.psmobile com.adobe.photoshopmix com.adobe.creativeapps
            com.brakefield.painter com.adsk.sketchbook com.sketchbook jp.ne.ibis.ibispaintx com.medibang.android.paint com.canva.editor com.niksoftware.snapseed com.vsco.cam
            com.picsart.studio com.lemon.lvoverseas com.camerasideas.instashot com.samsung.android.ardrawing com.google.ar.lens com.flickr.android
        """,
        Group.Shopping to """
            com.amazon.mShop com.ebay.mobile com.ebay.kleinanzeigen de.zalando com.etsy.android com.alibaba.aliexpresshd com.einnovation.temu com.zzkko com.contextlogic.wish
            fr.vinted com.depop de.momox com.rebuy.android de.otto com.cellular.ottohybrid de.cellular.ottohybrid de.bonprix com.hm.goenka com.inditex.zara com.asos.app
            com.aboutyou.mobile.app com.douglas.main com.sephora com.beautybay com.yesstyle.android com.ikea de.mediamarkt com.idealo.android de.check24 com.shopify.arrive com.shopify.shop
            de.dm.meindm.android de.rossmann com.rossmann at.helloagain.muellerde de.rewe de.edeka com.lidl com.lidl.eci.lidlplus de.aldi com.penny de.kaufland.app com.schwarz de.zooplus com.fressnapf com.joybuy.jdi
            com.walmart.android com.target.ui com.costco com.payback de.payback.client.android de.deutschlandcard.app com.picnic ch.publisheria.bring com.motatos.app
            com.yopeso.lieferando com.takeaway com.ubercab.eats com.wolt.android com.dd.doordash com.grubhub.android com.deliveroo.orderapp com.gorillas com.getir com.flink.consumer app.zugutfuerdietonne com.app.tgtg
            com.mcdonalds com.starbucks de.burgerking com.yum com.hellofresh com.chefkoch de.pixelhouse eu.thalia.app com.amazon.kindleshop de.obi com.lego
        """,
        Group.Money to """
            com.paypal com.google.android.apps.walletnfcrel com.myklarnamobile com.klarna com.revolut.revolut com.transferwise.android de.number26.android com.n26 com.commerzbank de.commerzbanking.mobil
            de.comdirect com.db.pwcc com.db.mm com.starfinanz de.fiducia.smartphone.android.banking com.ing com.dkb de.dkb com.santander com.bunq.android com.venmo com.squareup.cash com.chase com.wf.wellsfargo
            de.traderepublic.app com.scalable.capital com.robinhood.android com.coinbase com.binance com.bitpanda de.clark com.samsung.android.spay com.wise com.finanzguru de.finanzguru com.splitwise com.ynab
        """,
        Group.Navigation to """
            com.google.android.apps.maps com.google.earth net.osmand app.organicmaps com.waze com.here.app.maps com.citymapper.app com.ubercab com.bolt ee.mtakso.client me.lyft.android com.freenow taxi.android.client
            de.hafas de.bahn de.db com.flixbus de.flixbus com.omio com.trainline fr.sncf at.oebb ch.sbb mentz.com de.bvg de.vbb de.rmv de.hvv de.mvg de.swa com.booking com.airbnb.android com.expedia com.tripadvisor com.skyscanner net.skyscanner
            com.lufthansa com.ryanair com.easyjet com.comuto com.limebike com.tier com.voiapp de.miles_mobility com.sharenow de.adac com.nextbike com.polarsteps
        """,
        Group.Health to """
            fr.doctolib com.jameda de.tk com.barmer de.barmer de.aok com.dak de.dak de.ikk de.gematik com.google.android.apps.fitness com.google.android.apps.healthdata com.sec.android.app.shealth com.fitbit com.garmin.android.apps.connectmobile
            com.strava com.nike com.adidas com.runtastic com.calm.android com.getsomeheadspace com.myfitnesspal com.yazio com.fddb io.yuka com.clue.android com.flo org.iggymedia.periodtracker com.pg.oralb com.mysugr de.shop.apotheke
            shop.shop_apotheke com.docmorris com.withings com.huawei.health com.xiaomi.wearable com.polar com.freeletics com.gymshark
        """,
        Group.Office to """
            com.microsoft.office com.google.android.apps.docs.editors com.google.android.calendar com.google.android.keep com.google.android.apps.tasks com.samsung.android.calendar com.samsung.android.app.notes com.samsung.android.app.reminder
            md.obsidian notion.id com.evernote com.todoist com.ticktick.task com.trello com.asana.app com.adobe.reader com.adobe.scan.android org.libreoffice cn.wps com.collabora com.simplenote net.cozic.joplin org.standardnotes
            com.indeed.android.jobsearch com.stepstone jooble.org com.xing.android com.fiverr com.upwork de.arbeitsagentur com.governikus de.elster de.bund com.docusign com.habitrpg.android.habitica org.tasks com.anydo
        """,
        Group.Education to """
            com.duolingo com.babbel com.busuu com.memrise com.ankidroid com.ichi2.anki org.khanacademy.android org.coursera com.udemy com.quizlet com.google.android.apps.classroom com.moodle com.brilliant com.sololearn org.leo com.photomath
            com.amazon.kindle com.goodreads org.koreader com.google.android.apps.books
        """,
        Group.Development to "com.github.android com.gitlab com.termux org.connectbot com.server.auditor com.sonelli.juicessh com.arduino com.aide.ui com.foxdebug.acode com.mgit",
        Group.Tools to """
            com.google.android.apps.translate com.deepl com.google.android.apps.authenticator2 com.azure.authenticator com.authy.authy com.beemdevelopment.aegis com.bitwarden com.x8bit.bitwarden com.agilebits com.onepassword com.lastpass com.keepassdroid keepass2android com.kunzisoft.keepass
            com.samsung.android.samsungpass com.google.android.deskclock com.android.deskclock com.google.android.calculator com.google.android.apps.nbu.files com.google.android.documentsui com.google.android.apps.recorder com.google.android.inputmethod com.touchtype.swiftkey
            org.kde.kdeconnect_tp com.teamviewer com.anydesk com.wireguard com.nordvpn com.protonvpn ch.protonvpn net.mullvad.mullvadvpn com.tailscale
            com.amazon.dee.app com.amazon.storm com.philips.lighting com.tuya com.ikea.inter io.homeassistant com.google.android.apps.subscriptions com.google.android.apps.safetyhub
        """,
        Group.System to """
            com.android.vending com.sec.android.app.samsungapps com.huawei.appmarket com.amazon.venezia org.fdroid.fdroid com.aurora.store dev.imranr.obtainium com.android.settings com.samsung.android.goodlock com.samsung.android.themedesigner
            com.samsung.android.soundassistant com.samsung.android.keyscafe com.samsung.android.lool com.google.android.apps.wellbeing
        """,
    ).flatMap { (g, l) -> l.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it to g } }.toMap()
}
