package it.bric.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import it.bric.core.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

fun gzip(s: String): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()
fun gunzip(b: ByteArray): String = GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes().toString(Charsets.UTF_8) }

@Serializable class SavedRoute(val id: Long, val name: String, val created: Long, val length: Double, val up: Double, val down: Double, val matched: Double)
@Serializable data class Hike(val id: Long, val name: String, val start: Long, val end: Long?, val profile: String, val mode: String, val edits: List<Edit>, val stats: HikeStats?, val note: String = "")

/** Database unico. I dati grezzi (fix, event) si aggiungono soltanto, non si modificano mai. */
class Db(ctx: Context, name: String? = "bric.db") : SQLiteOpenHelper(ctx, name, null, VERSION) {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging(); db.setForeignKeyConstraintsEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) { V1.forEach(db::execSQL); for (v in 2..VERSION) migrate(db, v) }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { for (v in old + 1..new) migrate(db, v) }

    private fun migrate(db: SQLiteDatabase, to: Int) = when (to) {
        2 -> db.execSQL("ALTER TABLE hike ADD COLUMN note TEXT NOT NULL DEFAULT ''")
        else -> error("migrazione $to mancante")
    }

    private fun <T> list(sql: String, vararg a: String, f: (Cursor) -> T): List<T> = readableDatabase.rawQuery(sql, a).use { c -> ArrayList<T>(c.count).also { while (c.moveToNext()) it += f(c) } }

    // ── Impostazioni ──
    fun get(k: String): String? = list("SELECT v FROM kv WHERE k=?", k) { it.getString(0) }.firstOrNull()
    fun put(k: String, v: String) { writableDatabase.insertWithOnConflict("kv", null, ContentValues().apply { put("k", k); put("v", v) }, SQLiteDatabase.CONFLICT_REPLACE) }
    fun settings() = list("SELECT k,v FROM kv") { it.getString(0) to it.getString(1) }.toMap()

    // ── Percorsi ──
    fun addRoute(r: Route, gpx: ByteArray?, matched: Double, created: Long = System.currentTimeMillis()): Long = writableDatabase.insertOrThrow("route", null, ContentValues().apply {
        put("name", r.name); put("created", created); put("length", r.length); put("up", r.ascent); put("down", r.descent); put("matched", matched)
        put("data", gzip(BricJson.encodeToString(Route.serializer(), r))); put("gpx", gpx)
    })
    fun routes() = list("SELECT id,name,created,length,up,down,matched FROM route ORDER BY created DESC") { SavedRoute(it.getLong(0), it.getString(1), it.getLong(2), it.getDouble(3), it.getDouble(4), it.getDouble(5), it.getDouble(6)) }
    fun route(id: Long): Route? = list("SELECT data,name FROM route WHERE id=?", "$id") { BricJson.decodeFromString(Route.serializer(), gunzip(it.getBlob(0))).renamed(it.getString(1)) }.firstOrNull()
    fun routeGpx(id: Long): ByteArray? = list("SELECT gpx FROM route WHERE id=?", "$id") { it.getBlob(0) }.firstOrNull()
    fun renameRoute(id: Long, n: String) { writableDatabase.update("route", ContentValues().apply { put("name", n) }, "id=?", arrayOf("$id")) }
    fun updateRoute(id: Long, r: Route) { writableDatabase.update("route", ContentValues().apply { put("length", r.length); put("up", r.ascent); put("down", r.descent); put("data", gzip(BricJson.encodeToString(Route.serializer(), r))) }, "id=?", arrayOf("$id")) }
    fun deleteRoute(id: Long) { writableDatabase.delete("route", "id=?", arrayOf("$id")) }

    // ── Uscite ──
    fun startHike(name: String, start: Long, profile: String, mode: GpsMode, route: Route?): Long = writableDatabase.insertOrThrow("hike", null, ContentValues().apply {
        put("name", name); put("start", start); put("profile", profile); put("mode", mode.name)
        put("route", route?.let { gzip(BricJson.encodeToString(Route.serializer(), it)) })
    })
    private fun hike(c: Cursor) = Hike(c.getLong(0), c.getString(1), c.getLong(2), if (c.isNull(3)) null else c.getLong(3), c.getString(4), c.getString(5),
        BricJson.decodeFromString(ListSerializer(Edit.serializer()), c.getString(6)), if (c.isNull(7)) null else BricJson.decodeFromString(HikeStats.serializer(), c.getString(7)), c.getString(8))
    fun hikes() = list("SELECT $HIKE FROM hike WHERE end IS NOT NULL ORDER BY start DESC", f = ::hike)
    fun activeHike() = list("SELECT $HIKE FROM hike WHERE end IS NULL ORDER BY start DESC LIMIT 1", f = ::hike).firstOrNull()
    fun hike(id: Long) = list("SELECT $HIKE FROM hike WHERE id=?", "$id", f = ::hike).firstOrNull()
    fun hikeRoute(id: Long): Route? = list("SELECT route FROM hike WHERE id=?", "$id") { it.getBlob(0) }.firstOrNull()?.let { BricJson.decodeFromString(Route.serializer(), gunzip(it)) }
    fun endHike(id: Long, t: Long, s: HikeStats) { writableDatabase.update("hike", ContentValues().apply { put("end", t); put("stats", BricJson.encodeToString(HikeStats.serializer(), s)) }, "id=?", arrayOf("$id")) }
    fun renameHike(id: Long, n: String) { writableDatabase.update("hike", ContentValues().apply { put("name", n) }, "id=?", arrayOf("$id")) }
    fun setEdits(id: Long, e: List<Edit>, s: HikeStats) { writableDatabase.update("hike", ContentValues().apply {
        put("edits", BricJson.encodeToString(ListSerializer(Edit.serializer()), e)); put("stats", BricJson.encodeToString(HikeStats.serializer(), s)) }, "id=?", arrayOf("$id")) }
    fun deleteHike(id: Long) { writableDatabase.delete("hike", "id=?", arrayOf("$id")) }

    fun addFix(h: Long, f: Fix) { writableDatabase.insertOrThrow("fix", null, ContentValues().apply { put("hike", h); put("t", f.t); put("lat", f.lat); put("lon", f.lon); if (!f.ele.isNaN()) put("ele", f.ele); put("acc", f.acc) }) }
    fun fixes(h: Long) = list("SELECT t,lat,lon,ele,acc FROM fix WHERE hike=? ORDER BY t,rowid", "$h") { Fix(it.getLong(0), it.getDouble(1), it.getDouble(2), if (it.isNull(3)) Double.NaN else it.getDouble(3), it.getDouble(4)) }
    fun addEvent(h: Long, e: HikeEvent) { writableDatabase.insertOrThrow("event", null, ContentValues().apply { put("hike", h); put("t", e.t); put("data", gzip(BricJson.encodeToString(HikeEvent.serializer(), e))) }) }
    fun events(h: Long) = list("SELECT data FROM event WHERE hike=? ORDER BY t,rowid", "$h") { BricJson.decodeFromString(HikeEvent.serializer(), gunzip(it.getBlob(0))) }

    // ── Profili ──
    fun profiles(): List<Profile> {
        val l = list("SELECT data FROM profile ORDER BY rowid") { BricJson.decodeFromString(Profile.serializer(), it.getString(0)) }
        if (l.isNotEmpty()) return l
        return Profile.defaults().onEach(::saveProfile)
    }
    fun saveProfile(p: Profile) {
        val v = ContentValues().apply { put("id", p.id); put("data", BricJson.encodeToString(Profile.serializer(), p)) }
        if (writableDatabase.update("profile", v, "id=?", arrayOf(p.id)) == 0) writableDatabase.insertOrThrow("profile", null, v)
    }
    fun deleteProfile(id: String) { writableDatabase.delete("profile", "id=?", arrayOf(id)) }

    companion object {
        const val VERSION = 2
        private const val HIKE = "id,name,start,end,profile,mode,edits,stats,note"
        /** Schema della prima versione: non modificarlo, aggiungi una migrazione. */
        val V1 = listOf(
            "CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)",
            "CREATE TABLE route(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created INTEGER NOT NULL, length REAL, up REAL, down REAL, matched REAL, data BLOB NOT NULL, gpx BLOB)",
            "CREATE TABLE hike(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, start INTEGER NOT NULL, end INTEGER, profile TEXT NOT NULL, mode TEXT NOT NULL, route BLOB, edits TEXT NOT NULL DEFAULT '[]', stats TEXT)",
            "CREATE TABLE fix(hike INTEGER NOT NULL REFERENCES hike(id) ON DELETE CASCADE, t INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, ele REAL, acc REAL NOT NULL)",
            "CREATE INDEX fix_h ON fix(hike,t)",
            "CREATE TABLE event(hike INTEGER NOT NULL REFERENCES hike(id) ON DELETE CASCADE, t INTEGER NOT NULL, data BLOB NOT NULL)",
            "CREATE INDEX event_h ON event(hike,t)",
            "CREATE TABLE profile(id TEXT PRIMARY KEY, data TEXT NOT NULL)")
    }
}

// ── Backup in un unico file ───────────────────────────────────
@Serializable class BackupRoute(val name: String, val created: Long, val matched: Double, val route: Route, val gpx: String?)
@Serializable class BackupHike(val name: String, val start: Long, val end: Long, val profile: String, val mode: String, val route: Route?, val edits: List<Edit>, val stats: HikeStats, val fixes: List<Fix>, val events: List<HikeEvent>)
@Serializable class BackupFile(val app: String = "bric", val version: Int = 1, val created: Long, val settings: Map<String, String>, val profiles: List<Profile>, val routes: List<BackupRoute>, val hikes: List<BackupHike>)

object Backup {
    fun export(db: Db): ByteArray {
        val b64 = java.util.Base64.getEncoder()
        return gzip(BricJson.encodeToString(BackupFile.serializer(), BackupFile(created = System.currentTimeMillis(), settings = db.settings().filterKeys { it !in LOCAL }, profiles = db.profiles(),
            routes = db.routes().map { BackupRoute(it.name, it.created, it.matched, db.route(it.id)!!, db.routeGpx(it.id)?.let(b64::encodeToString)) },
            hikes = db.hikes().map { h -> BackupHike(h.name, h.start, h.end!!, h.profile, h.mode, db.hikeRoute(h.id), h.edits, h.stats!!, db.fixes(h.id), db.events(h.id)) })))
    }

    fun parse(b: ByteArray): BackupFile {
        val f = try { BricJson.decodeFromString(BackupFile.serializer(), gunzip(b)) } catch (e: Exception) { throw IllegalArgumentException("backup") }
        require(f.app == "bric" && f.version <= 1) { "versione" }
        return f
    }

    /** Aggiunge i dati senza duplicare ciò che c'è già. Tutto o niente. */
    fun import(db: Db, f: BackupFile): Int {
        val d = db.writableDatabase; var n = 0
        d.beginTransaction()
        try {
            f.settings.forEach { (k, v) -> db.put(k, v) }
            f.profiles.forEach(db::saveProfile)
            val have = db.routes().map { it.name to it.created }.toSet(); val hh = db.hikes().map { it.start }.toSet()
            for (r in f.routes) if (r.name to r.created !in have) { db.addRoute(r.route.renamed(r.name), r.gpx?.let { java.util.Base64.getDecoder().decode(it) }, r.matched, r.created); n++ }
            for (h in f.hikes) if (h.start !in hh) {
                val id = db.startHike(h.name, h.start, h.profile, GpsMode.valueOf(h.mode), h.route)
                h.fixes.forEach { db.addFix(id, it) }; h.events.forEach { db.addEvent(id, it) }
                db.endHike(id, h.end, h.stats); db.setEdits(id, h.edits, h.stats); n++
            }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
        return n
    }
    private val LOCAL = setOf("onboarded", "lastUpdateCheck", "noOwn", "track")
}
