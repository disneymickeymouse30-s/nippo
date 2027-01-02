package jp.nippo.unko

import android.content.Context
import android.location.Address
import android.location.Geocoder
import jp.nippo.core.LatLng
import jp.nippo.core.RestAreas
import jp.nippo.core.SegmentType
import jp.nippo.core.TripResult
import jp.nippo.core.distanceM
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToLong

/** 利用者が名前を付けた地点。 */
data class Place(val id: Long, val name: String, val pos: LatLng)

/** 約10m四方で同じ値になる、住所の控えのキー。 */
fun spotKey(p: LatLng): Long = (p.lat * 10_000).roundToLong() * 10_000_000 + (p.lng * 10_000).roundToLong()

/** 地点の呼び名。登録した地点名、SA・PAの名前、住所の順に探す。初回はSA・PAの一覧を読むので、画面の描画中には作らない。 */
class PlaceNames(private val places: List<Place>, private val addresses: Map<Long, String>) {
    private val restAreas = RestAreas.japan

    /** 近くに登録した地点。複数あれば最も近いもの。 */
    fun registered(p: LatLng): Place? = places.map { it to distanceM(it.pos, p) }
        .filter { it.second <= RADIUS_M }.minByOrNull { it.second }?.first

    /** 通信なしでわかる名前。 */
    fun name(p: LatLng): String? = registered(p)?.name ?: restAreas.at(p)

    fun address(p: LatLng): String? = addresses[spotKey(p)]

    fun label(p: LatLng): String? = name(p) ?: address(p)

    companion object {
        /** 登録した地点から、この距離までを同じ場所とみなす。 */
        const val RADIUS_M = 100.0
    }
}

/** 停車地点と、運行の最初と最後の位置。進行中の区間の終わりは、まだ動くので含めない。 */
fun TripResult.spots(): List<LatLng> = (
    listOfNotNull(segments.firstOrNull()?.startPos) +
        segments.filter { it.type == SegmentType.STOP }.mapNotNull { it.startPos } +
        listOfNotNull(segments.lastOrNull()?.takeIf { it.endMs != null }?.endPos)
    ).distinct()

/** 住所を調べて運行ごとに控える。Android標準の住所検索を使うので、APIキーも料金も要らない。通信は必要。 */
class AddressBook(context: Context, private val db: Db) {
    private val geocoder = Geocoder(context, Locale.JAPAN)
    private val mutex = Mutex()

    fun names(tripId: Long) = PlaceNames(db.places(), db.addresses(tripId))

    /** 名前も住所もわからない地点の住所を調べる。通信できなければやめて、次に開いたときに調べる。 */
    suspend fun fill(tripId: Long, result: TripResult) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val names = names(tripId)
            try {
                result.spots().filter { names.label(it) == null }.distinctBy(::spotKey).forEach { p ->
                    @Suppress("DEPRECATION") // 代わりの非同期版は Android 13 以降だけ
                    val found = geocoder.getFromLocation(p.lat, p.lng, 1)?.firstOrNull()
                    found?.let(::shortAddress)?.let { db.saveAddress(tripId, spotKey(p), it) }
                }
            } catch (_: IOException) {
                // 圏外や混雑。控えないので、次の機会に調べ直す。
            }
        }
    }
}

private val PLUS_CODE = Regex("[23456789CFGHJMPQRVWX]{2,8}\\+[23456789CFGHJMPQRVWX]{2,3}")

/** 「日本、〒100-0005 東京都千代田区丸の内１丁目９−１」から国名と郵便番号を除き、数字と横棒をそろえる。 */
internal fun shortAddress(a: Address): String? {
    val line = Normalizer.normalize(a.getAddressLine(0).orEmpty(), Normalizer.Form.NFKC)
        .replace(Regex("(?<=\\d)[‐–−ー](?=\\d)"), "-")
        .replace(Regex("^日本[、,]?\\s*"), "")
        .replace(Regex("〒?\\d{3}-\\d{4}\\s*"), "")
        .trim(' ', ',', '、')
    // 番地のない場所では、住所の代わりに「PQ9G+5R」のような符号が返ることがある。
    val text = if (PLUS_CODE in line) listOfNotNull(a.adminArea, a.locality, a.subLocality, a.thoroughfare).joinToString("") else line
    return text.ifEmpty { null }
}
