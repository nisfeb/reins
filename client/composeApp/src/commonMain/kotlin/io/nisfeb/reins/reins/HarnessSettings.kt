package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * A machine's harness settings: the harness-config pseudo-agent edits five
 * sections of its harness.json (cost caps, backups, the shell, who may
 * open one, and auto-allow). Each look and each save is one short session. Only the
 * machine's owner may (its comet itself, or its only allowed ship): the
 * host's desk nacks anyone else.
 */
const val HARNESS_CONFIG_AGENT = "harness-config"
const val BACKUPS_GLOB = "~/reins-bak-*"
const val GET_SETTINGS_OPTS = """{"action":"get"}"""

/** Whether a machine's harness can be set from here: [UpdateFirst] for one too old to list harness-config. */
enum class SettingsAvailability { Available, UpdateFirst, Unknown }

fun settingsAvailability(agents: List<AgentDesc>?): SettingsAvailability = when {
    agents == null -> SettingsAvailability.Unknown
    agents.any { it.id == HARNESS_CONFIG_AGENT } -> SettingsAvailability.Available
    else -> SettingsAvailability.UpdateFirst
}

data class CapsSettings(
    val perSessionUsd: Double? = null, val perDayUsd: Double? = null,
    val perSessionTokens: Long? = null, val perDayTokens: Long? = null, val warnPct: Int? = null,
)
data class BackupSettings(val sshTarget: String, val sshPort: Int, val glob: String = BACKUPS_GLOB, val keep: Int)
data class HarnessSettings(
    val claudeCaps: CapsSettings?, val backups: BackupSettings?, val shell: Boolean, val shellControllers: List<String>,
    /** Seconds after which the harness allows a permission request no one answered; null leaves it waiting. */
    val autoAllowSeconds: Int? = null,
)

/** The waits the settings screen offers for auto-allow, in seconds (the harness takes 10 to 540). */
val AUTO_ALLOW_CHOICES = listOf(30, 60, 120, 300)

fun autoAllowLabel(seconds: Int?): String = when {
    seconds == null -> "Off"
    seconds < 60 -> "$seconds s"
    seconds % 60 == 0 -> "${seconds / 60} min"
    else -> "${seconds / 60} min ${seconds % 60} s"
}

/** A settings session as the screen shows it: still going, the settings it sent, or why it could not. */
data class HarnessSettingsView(
    val loading: Boolean,
    val settings: HarnessSettings? = null,
    val applied: List<String> = emptyList(),
    val restart: List<String> = emptyList(),
    val error: String? = null,
    /** The host refused us as not its owner: read-only from the app. */
    val readOnly: Boolean = false,
    /** The harness there is too old to have settings. */
    val updateFirst: Boolean = false,
)

private fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

private fun parseSettings(o: JsonObject): HarnessSettings? {
    val caps = (o["claudeCaps"] as? JsonObject)?.let { c ->
        CapsSettings(num(c["perSessionUsd"]), num(c["perDayUsd"]), c["perSessionTokens"].asLong(),
            c["perDayTokens"].asLong(), c["warnPct"].asLong()?.toInt())
    }
    val backups = (o["backups"] as? JsonObject)?.let { b ->
        BackupSettings(b["sshTarget"].asStr() ?: return null, b["sshPort"].asLong()?.toInt() ?: return null,
            b["glob"].asStr() ?: BACKUPS_GLOB, b["keep"].asLong()?.toInt() ?: 5)
    }
    val shell = (o["shell"] as? JsonPrimitive)?.content == "true"
    val ctl = (o["shellControllers"] as? JsonArray).orEmpty().mapNotNull { it.asStr() }
    return HarnessSettings(caps, backups, shell, ctl, o["autoAllowSeconds"].asLong()?.toInt())
}

fun harnessSettingsView(st: SessionUiState?): HarnessSettingsView {
    val log = st?.log.orEmpty()
    val block = log.asReversed().firstNotNullOfOrNull { (_, e) ->
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return@firstNotNullOfOrNull null
        (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.takeIf { "harnessConfig" in it }
    }
    val detail = latestStatus(log)?.detail
    val why = listOfNotNull(st?.error, detail).joinToString(" ")
    if ("unknown agent" in why) return HarnessSettingsView(false, updateFirst = true)
    if (block != null) {
        val cfg = block["harnessConfig"] as? JsonObject
        return HarnessSettingsView(false, cfg?.let { parseSettings(it) },
            (block["applied"] as? JsonArray).orEmpty().mapNotNull { it.asStr() },
            (block["restart"] as? JsonArray).orEmpty().mapNotNull { it.asStr() })
    }
    return when {
        // a remote host's nack reaches us only as this
        st?.status == "unreachable" && detail == "command rejected by host" -> HarnessSettingsView(false, readOnly = true)
        "owner-only" in why -> HarnessSettingsView(false, readOnly = true)
        st?.status == "failed" || st?.status == "unreachable" || st?.error != null ->
            HarnessSettingsView(false, error = detail?.ifBlank { null } ?: st?.error ?: "harness settings failed")
        else -> HarnessSettingsView(loading = true)
    }
}

private fun capsJson(c: CapsSettings): JsonObject = buildJsonObject {
    c.perSessionUsd?.let { put("perSessionUsd", it) }
    c.perDayUsd?.let { put("perDayUsd", it) }
    c.perSessionTokens?.let { put("perSessionTokens", it) }
    c.perDayTokens?.let { put("perDayTokens", it) }
    c.warnPct?.let { put("warnPct", it) }
}

private fun backupsJson(b: BackupSettings): JsonObject = buildJsonObject {
    put("sshTarget", b.sshTarget); put("sshPort", b.sshPort); put("glob", b.glob); put("keep", b.keep)
}

/** The set request from [before] to [after]: changed sections only (null removes one); null when nothing changed. */
fun settingsSetOpts(before: HarnessSettings, after: HarnessSettings): String? {
    val o = buildJsonObject {
        put("action", "set")
        if (after.claudeCaps != before.claudeCaps) put("claudeCaps", after.claudeCaps?.let { capsJson(it) } ?: JsonNull)
        if (after.backups != before.backups) put("backups", after.backups?.let { backupsJson(it) } ?: JsonNull)
        if (after.shell != before.shell) put("shell", after.shell)
        val turningOn = after.shell && !before.shell
        if (turningOn || after.shellControllers != before.shellControllers) {
            put("shellControllers", JsonArray(after.shellControllers.map { JsonPrimitive(it) }))
        }
        if (turningOn) put("confirmShell", true)
        if (after.autoAllowSeconds != before.autoAllowSeconds) {
            put("autoAllowSeconds", after.autoAllowSeconds?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }
    return if (o.size > 1) o.toString() else null
}

/** What a save would remove, each to be confirmed first. */
fun removals(before: HarnessSettings, after: HarnessSettings): List<String> = listOfNotNull(
    "the cost caps".takeIf { before.claudeCaps != null && after.claudeCaps == null },
    "the backups".takeIf { before.backups != null && after.backups == null },
)

/** The screen's fields, as typed. */
data class SettingsForm(
    val capsOn: Boolean, val perSessionUsd: String, val perDayUsd: String, val warnPct: String,
    val backupsOn: Boolean, val sshTarget: String, val sshPort: String, val keep: String,
    val shell: Boolean, val controllers: String,
    val autoAllowSeconds: Int? = null,
)

private fun money(d: Double?): String = d?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() }.orEmpty()

fun settingsForm(s: HarnessSettings): SettingsForm = SettingsForm(
    s.claudeCaps != null, money(s.claudeCaps?.perSessionUsd), money(s.claudeCaps?.perDayUsd),
    s.claudeCaps?.warnPct?.toString().orEmpty(),
    s.backups != null, s.backups?.sshTarget.orEmpty(), s.backups?.sshPort?.toString() ?: "22", s.backups?.keep?.toString() ?: "5",
    s.shell, s.shellControllers.joinToString(" "), s.autoAllowSeconds,
)

private val TARGET = Regex("^[a-z_][a-z0-9_-]{0,31}@[A-Za-z0-9][A-Za-z0-9.-]{0,252}$")

/** The form as settings, checked as the harness checks them; the token caps, not on the screen, kept from [loaded]. */
fun parseSettingsForm(f: SettingsForm, loaded: HarnessSettings): Pair<HarnessSettings?, List<String>> {
    val errs = mutableListOf<String>()
    fun usd(label: String, s: String): Double? {
        if (s.isBlank()) return null
        val v = s.trim().removePrefix("$").toDoubleOrNull()
        if (v == null || !v.isFinite() || v <= 0 || v > 10_000) { errs += "$label must be above 0 and at most 10000"; return null }
        return v
    }
    val caps = if (!f.capsOn) null else {
        val ps = usd("Cap per session", f.perSessionUsd)
        val pd = usd("Cap per day", f.perDayUsd)
        val warn = if (f.warnPct.isBlank()) null else f.warnPct.trim().toIntOrNull()?.takeIf { it in 1..99 }
            ?: run { errs += "Warn at must be a whole percent from 1 to 99"; null }
        val c = CapsSettings(ps, pd, loaded.claudeCaps?.perSessionTokens, loaded.claudeCaps?.perDayTokens, warn)
        if (listOf(c.perSessionUsd, c.perDayUsd, c.perSessionTokens, c.perDayTokens).all { it == null } &&
            f.perSessionUsd.isBlank() && f.perDayUsd.isBlank()) errs += "Set a cap per session or per day, or turn the caps off"
        c
    }
    val backups = if (!f.backupsOn) null else {
        val t = f.sshTarget.trim()
        if (!TARGET.matches(t)) errs += "The ssh target must be user@host"
        val port = f.sshPort.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: run { errs += "The ssh port must be from 1 to 65535"; 0 }
        val keep = f.keep.trim().toIntOrNull()?.takeIf { it in 1..100 } ?: run { errs += "Keep must be a whole number from 1 to 100"; 0 }
        BackupSettings(t, port, BACKUPS_GLOB, keep)
    }
    val ctl = f.controllers.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
    ctl.filterNot { isCanonicalPatp(it) }.forEach { errs += "$it is not a ship name" }
    if (ctl.size != ctl.distinct().size) errs += "A shell controller is listed twice"
    if (ctl.size > 16) errs += "At most 16 shell controllers"
    if (f.shell && ctl.isEmpty()) errs += "The shell needs at least one controller"
    val s = HarnessSettings(caps, backups, f.shell, ctl, f.autoAllowSeconds)
    return if (errs.isEmpty()) s to emptyList() else null to errs
}

// Canonical @p, as Hoon prints it (the harness checks the same way).
private const val PRE = "dozmarbinwansamlitsighidfidlissogdirwacsabwissibrigsoldopmodfoglidhopdardorlorhodfolrintogsilmir" +
    "holpaslacrovlivdalsatlibtabhanticpidtorbolfosdotlosdilforpilramtirwintadbicdifrocwidbisdasmidlop" +
    "rilnardapmolsanlocnovsitnidtipsicropwitnatpanminritpodmottamtolsavposnapnopsomfinfonbanmorworsip" +
    "ronnorbotwicsocwatdolmagpicdavbidbaltimtasmalligsivtagpadsaldivdactansidfabtarmonranniswolmispal" +
    "lasdismaprabtobrollatlonnodnavfignomnibpagsopralbilhaddocridmocpacravripfaltodtiltinhapmicfanpat" +
    "taclabmogsimsonpinlomrictapfirhasbosbatpochactidhavsaplindibhosdabbitbarracparloddosbortochilmac" +
    "tomdigfilfasmithobharmighinradmashalraglagfadtopmophabnilnosmilfopfamdatnoldinhatnacrisfotribhoc" +
    "nimlarfitwalrapsarnalmoslandondanladdovrivbacpollaptalpitnambonrostonfodponsovnocsorlavmatmipfip"
private const val SUF = "zodnecbudwessevpersutletfulpensytdurwepserwylsunrypsyxdyrnuphebpeglupdepdysputlughecryttyvsydnex" +
    "lunmeplutseppesdelsulpedtemledtulmetwenbynhexfebpyldulhetmevruttylwydtepbesdexsefwycburderneppur" +
    "rysrebdennutsubpetrulsynregtydsupsemwynrecmegnetsecmulnymtevwebsummutnyxrextebfushepbenmuswyxsym" +
    "selrucdecwexsyrwetdylmynmesdetbetbeltuxtugmyrpelsyptermebsetdutdegtexsurfeltudnuxruxrenwytnubmed" +
    "lytdusnebrumtynseglyxpunresredfunrevrefmectedrusbexlebduxrynnumpyxrygryxfeptyrtustyclegnemfermer" +
    "tenlusnussyltecmexpubrymtucfyllepdebbermughuttunbylsudpemdevlurdefbusbeprunmelpexdytbyttyplevmyl" +
    "wedducfurfexnulluclennerlexrupnedlecrydlydfenwelnydhusrelrudneshesfetdesretdunlernyrsebhulrylludrem" +
    "lysfynwerrycsugnysnyllyndyndemluxfedsedbecmunlyrtesmudnytbyrsenwegfyrmurtelreptegpecnelnevfes"

private fun sylIndex(list: String, s: String): Int = (0 until 256).firstOrNull { list.startsWith(s, it * 3) } ?: -1

fun isCanonicalPatp(p: String): Boolean {
    if (!Regex("^~[a-z-]{3,}$").matches(p)) return false
    val letters = p.drop(1).replace("-", "")
    val n: java.math.BigInteger = if (letters.length == 3) {
        sylIndex(SUF, letters).takeIf { it >= 0 }?.toBigInteger() ?: return false
    } else {
        if (letters.length % 6 != 0 || letters.length > 48) return false
        var acc = java.math.BigInteger.ZERO
        for (i in letters.indices step 6) {
            val hi = sylIndex(PRE, letters.substring(i, i + 3)); val lo = sylIndex(SUF, letters.substring(i + 3, i + 6))
            if (hi < 0 || lo < 0) return false
            acc = acc.shiftLeft(16).or((hi * 256 + lo).toBigInteger())
        }
        acc
    }
    return renderPatp(n) == p
}

private fun renderPatp(n0: java.math.BigInteger): String {
    if (n0 < 256.toBigInteger()) return "~" + SUF.substring(n0.toInt() * 3, n0.toInt() * 3 + 3)
    var n = n0
    var rep = ""
    var imp = 0
    val mask = 0xffff.toBigInteger()
    while (n.signum() > 0) {
        val log = n.and(mask).toInt()
        val sep = if (imp % 4 == 0) (if (imp == 0) "" else "--") else "-"
        rep = PRE.substring((log shr 8) * 3, (log shr 8) * 3 + 3) + SUF.substring((log and 0xff) * 3, (log and 0xff) * 3 + 3) + sep + rep
        n = n.shiftRight(16); imp++
    }
    return "~$rep"
}
