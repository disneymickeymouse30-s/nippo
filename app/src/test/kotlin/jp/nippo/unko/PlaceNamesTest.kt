package jp.nippo.unko

import android.location.Address
import android.location.Geocoder
import androidx.test.core.app.ApplicationProvider
import jp.nippo.core.Fix
import jp.nippo.core.LatLng
import jp.nippo.core.SegmentType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.IOException
import java.util.Locale

/** 端末の住所検索の代わり。 */
@Implements(Geocoder::class)
class FakeGeocoder {
    @Implementation fun getFromLocation(lat: Double, lng: Double, max: Int): List<Address> {
        calls += LatLng(lat, lng)
        if (offline) throw IOException("Service not Available")
        return listOf(Address(Locale.JAPAN).apply { setAddressLine(0, "日本、〒230-0051 神奈川県横浜市鶴見区鶴見中央４丁目${calls.size}−２５") })
    }

    companion object {
        var offline = false
        val calls = mutableListOf<LatLng>()
    }
}

@RunWith(RobolectricTestRunner::class)
class PlaceNamesTest {
    private val db get() = ApplicationProvider.getApplicationContext<App>().db
    private val here = LatLng(35.0, 139.0)
    private fun east(m: Double) = LatLng(35.0, 139.0 + m / 91_085)

    private fun address(line: String, set: Address.() -> Unit = {}) =
        shortAddress(Address(Locale.JAPAN).apply { setAddressLine(0, line); set() })

    @Test fun `住所の国名と郵便番号を除き、表記をそろえる`() {
        assertEquals("東京都千代田区丸の内1丁目9-1", address("日本、〒100-0005 東京都千代田区丸の内１丁目９−１"))
        assertEquals("大阪府大阪市北区梅田3-1-3 サウスゲートタワー1F", address("日本、〒530-0001 大阪府大阪市北区梅田３−１−３ サウスゲートタワー1F"))
        assertEquals("静岡県富士宮市", address("PQ9G+5R 富士宮市、静岡県") { adminArea = "静岡県"; locality = "富士宮市" })
        assertNull(address("日本"))
    }

    @Test fun `登録した地点は100m以内で、近いほうの名前が付く`() {
        val names = PlaceNames(listOf(Place(1, "A倉庫", here), Place(2, "B商店", east(90.0))), emptyMap())
        assertEquals("A倉庫", names.label(east(-95.0)))
        assertEquals("A倉庫", names.label(east(40.0)))
        assertEquals("B商店", names.label(east(50.0)))
        assertNull(names.label(east(-105.0)))
    }

    private fun trip(): Trip {
        val t = db.startTrip(1_800_000_000_000, 5, 30)
        for (i in 0..390) db.addPoint(t.id, Fix(t.startedAt + i * 2000L, 35.0, 139.0 + minOf(i, 150) * 20.0 / 91_085, 8f))
        db.finishTrip(t, t.startedAt + 780_000)
        return db.trip(t.id)!!
    }

    private fun fill(book: AddressBook, t: Trip, r: jp.nippo.core.TripResult) = runBlocking { book.fill(t.id, r) }

    @Test @Config(shadows = [FakeGeocoder::class]) fun `名前のない地点だけ住所を調べ、一度調べたら控えを使う`() {
        FakeGeocoder.calls.clear()
        val book = AddressBook(ApplicationProvider.getApplicationContext(), db)
        val t = trip()
        val r = db.compute(t, 0)
        val stop = r.segments.single { it.type == SegmentType.STOP }.startPos!!

        FakeGeocoder.offline = true
        fill(book, t, r)
        assertEquals("圏外なら最初の1件であきらめる", 1, FakeGeocoder.calls.size)
        assertNull(book.names(t.id).label(stop))

        FakeGeocoder.offline = false
        db.addPlace("自宅", r.segments.first().startPos!!)
        fill(book, t, r)
        assertEquals("登録済みの出発地は調べない", 2, FakeGeocoder.calls.size)
        assertTrue(book.names(t.id).label(stop)!!.startsWith("神奈川県横浜市鶴見区鶴見中央4丁目"))
        fill(book, t, r)
        assertEquals(2, FakeGeocoder.calls.size)

        // 過去の運行にも、後から登録した名前が付く。名前を消すと住所に戻る。
        db.addPlace("鶴見営業所", stop)
        assertEquals("鶴見営業所", book.names(t.id).label(stop))
        db.renamePlace(db.places().last().id, "鶴見支店")
        assertEquals("鶴見支店", book.names(t.id).label(stop))
        db.deletePlace(db.places().last().id)
        assertTrue(book.names(t.id).label(stop)!!.startsWith("神奈川県"))

        db.deleteTrip(t.id)
        assertTrue("運行を削除すると住所の控えも消える", db.addresses(t.id).isEmpty())
        db.saveAddress(t.id, 1, "削除の後に届いた住所")
        assertTrue(db.addresses(t.id).isEmpty())
    }
}
