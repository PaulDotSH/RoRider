package cmmh.rorider.engine

import kotlin.random.Random
import kotlin.test.*

/** Texts marked "real" are transcribed from screenshots drivers posted publicly; names and addresses are changed. */
class OfferParserTest {
    private fun read(p: Platform, vararg l: String, src: Source = Source.TREE) = OfferParser.parse(p, l.toList(), src)
    private fun offer(p: Platform, vararg l: String, src: Source = Source.TREE) =
        assertIs<Reading.Found>(read(p, *l, src = src)).offer

    @Test fun `real uber RO card over Waze`() {
        val o = offer(Platform.UBER, "UberX", "Exclusivă", "23,96 RON", "4,92", "Câștig net (fără comisionul Uber)",
            "La 7 min. (4.4 km) distanță", "Calea Exemplului 133, București", "Cursă: 22 min. (11.8 km)", "Bulevardul Probei 118,", "București")
        assertEquals(23.96, o.fare); assertEquals("RON", o.currency)
        assertEquals(Leg(7, 4.4), o.pickup); assertEquals(Leg(22, 11.8), o.trip)
        assertEquals("Calea Exemplului 133, București", o.pickupAddress)
        assertEquals("Bulevardul Probei 118, București", o.destAddress)
        assertEquals("UberX", o.product); assertTrue(o.issues.isEmpty())
    }

    @Test fun `real uber RO long trip chip is not a leg`() {
        val o = offer(Platform.UBER, "UberX", "32,69 RON", "La 5 min. (2.3 km) distanță", "Strada Siliștii 27, București",
            "Cursă: 43 min. (22.9 km)", "Strada Exemplelor 48, Măgurele", "Cursă lungă (peste 35 min.)", "Acceptă")
        assertEquals(Leg(43, 22.9), o.trip); assertEquals("Strada Exemplelor 48, Măgurele", o.destAddress)
    }

    @Test fun `real uber RO match button and tiny trip`() {
        val o = offer(Platform.UBER, "UberX", "28,25 RON", "La 25 min. (21.5 km) distanță", "DJ412A 5, Popești",
            "Cursă: 1 min (0.2 km)", "DJ412A 900, Popești", "Potrivire")
        assertEquals(Leg(25, 21.5), o.pickup); assertEquals(Leg(1, 0.2), o.trip)
        assertEquals("DJ412A 900, Popești", o.destAddress)
    }

    @Test fun `real uber RO accepted ride is not an offer`() = assertEquals(Reading.OnTrip,
        read(Platform.UBER, "Asociat cursei", "UberX", "1.713,08 RON", "La 16 min. (4.2 km) distanță", "București",
            "Cursă: 6 h 11 min. (424.6 km)", "Iași", "Începe navigarea"))

    @Test fun `hours and thousands in RO`() {
        val o = offer(Platform.UBER, "1.713,08 RON", "La 16 min. (4.2 km) distanță", "București", "Cursă: 6 h 11 min. (424.6 km)", "Iași", "Acceptă")
        assertEquals(1713.08, o.fare); assertEquals(Leg(371, 424.6), o.trip); assertTrue(o.issues.isEmpty())
    }

    @Test fun `real uber reservation knows only the trip`() {
        val o = offer(Platform.UBER, "Solicitare de rezervare", "UberX", "381,42 RON", "Mâine la 12:00 PM", "Cursă cu durata de 178 min. (159.0 km)", "Acceptă • 381,42 RON")
        assertEquals(381.42, o.fare); assertNull(o.pickup); assertEquals(Leg(178, 159.0), o.trip); assertTrue(Issue.PARTIAL in o.issues)
    }

    @Test fun `real bolt RO without trip leg stays partial`() {
        val o = offer(Platform.BOLT, "Refuză", "Pet", "Numerar", "Locaţie", "Oră", "1.017,70 lei (NET, taxe incluse)",
            "Refuzul cursei nu-ți va afecta rata de acceptare", "Maria • 5.0 ★", "Destinație curentă", "3 min • 1.6 km",
            "Strada General Ion Exemplu 10,", "Pitești", "Galați, România", "Acceptă următoarea cursă")
        assertEquals(1017.70, o.fare); assertEquals(Leg(3, 1.6), o.pickup); assertNull(o.trip)
        assertEquals("Strada General Ion Exemplu 10, Pitești", o.pickupAddress); assertEquals("Galați, România", o.destAddress)
        assertTrue(o.cash); assertTrue(o.freeToRefuse); assertEquals("Pet", o.product); assertNull(o.totalKm)
    }

    @Test fun `real bolt EN ignores the map bubble`() {
        val o = offer(Platform.BOLT, "938.9 km · 627 min", "Decline", "Economy", "Cash", "1.2x High demand", "R 4,286.36 (NET, tax included)",
            "Rider • 4.9 ★ (57)", "Current dropoff", "2 min • 1.2 km", "15 Sample Road, Delville, Ekurhuleni", "627 min • 938.9 km", "Zimbabwe Military Academy, Gweru", "Accept next ride")
        assertEquals(4286.36, o.fare); assertEquals(Leg(2, 1.2), o.pickup); assertEquals(Leg(627, 938.9), o.trip); assertEquals(1.2, o.multiplier)
    }

    @Test fun `real uber US miles and earnings above`() {
        val o = offer(Platform.UBER, "$37.74", "Swipe Up To Open", "UberX", "$279.72", "4.87", "4 mins (1.3 mi) away", "Burbank Blvd, Burbank",
            "5 hr 43 min (285.5 mi) trip", "Glenside & Heather Valley Dr, Las Vegas", "Long trip (45+ min)")
        assertEquals(279.72, o.fare); assertEquals("USD", o.currency); assertEquals(343, o.trip!!.min); assertEquals(459.468, o.trip.km, 0.01)
    }

    @Test fun `first card of a trip radar list wins`() {
        val o = offer(Platform.UBER, "Trip Radar", "£4.77", "£4.30 + est. holiday pay of £0.47", "5 mins (1.1 mi) away", "A Street, London", "6 mins (1.3 mi) trip", "B Road, London", "Match",
            "£18.74", "6 mins (1.1 mi) away", "C Road", "48 mins (7.8 mi) trip", "D Road", "Match")
        assertEquals(4.77, o.fare); assertEquals(6, o.trip!!.min); assertEquals("B Road, London", o.destAddress)
    }

    @Test fun `delivery total has both addresses`() {
        val o = offer(Platform.UBER, "Delivery (2)", "$6.06", "40 min (4.7 mi) total", "Hibachi Express", "S 12th Ave & W 1st St, Mount Vernon", "Match")
        assertEquals(40, o.totalMin); assertEquals("Hibachi Express", o.pickupAddress); assertEquals("S 12th Ave & W 1st St, Mount Vernon", o.destAddress)
    }

    @Test fun `bolt RO classic`() {
        val o = offer(Platform.BOLT, "1,3x", "Comfort", "45,00 lei (NET, taxe incluse)", "11 min • 3.5 km", "Strada Politehnicii 2, București", "23 min • 6,2 km", "Calea Vitan 289", "Acceptă", "Refuză")
        assertEquals(Leg(11, 3.5), o.pickup); assertEquals(Leg(23, 6.2), o.trip); assertEquals(1.3, o.multiplier)
        assertEquals("Strada Politehnicii 2, București", o.pickupAddress)
    }

    @Test fun `bolt legs split over nodes, metres, unspaced`() {
        val o = offer(Platform.BOLT, "18,40 lei (NET)", "1 min", "•", "300 m", "Strada A 1", "1 h 5 min", "42,5 km", "Strada B 2", "Acceptă")
        assertEquals(Leg(1, 0.3), o.pickup); assertEquals(Leg(65, 42.5), o.trip)
    }

    @Test fun `bolt stops are added to the trip`() {
        val o = offer(Platform.BOLT, "30,00 lei (NET)", "3 min • 1 km", "Strada A 1", "1 oprire", "5 min • 2 km", "Strada B 2", "10 min • 4 km", "Strada C 3", "Acceptă")
        assertEquals(Leg(3, 1.0), o.pickup); assertEquals(Leg(15, 6.0), o.trip); assertEquals(1, o.stops); assertEquals("Strada C 3", o.destAddress)
    }

    @Test fun `bolt remaining ride leg is skipped`() {
        val o = offer(Platform.BOLT, "30,00 lei (NET)", "6 min • 2,5 km", "Destinație curentă", "3 min • 1 km", "Strada A 1", "10 min • 4 km", "Strada B 2", "Acceptă următoarea cursă")
        assertEquals(Leg(3, 1.0), o.pickup); assertEquals(Leg(10, 4.0), o.trip)
    }

    @Test fun `toll, bonus and balance are not the fare`() {
        val o = offer(Platform.BOLT, "Sold 412,00 lei", "Bonus 10,00 lei", "52,00 lei (NET)", "Taxă de drum 13,00 lei", "4 min • 2 km", "20 min • 25 km", "Acceptă")
        assertEquals(52.0, o.fare); assertEquals(13.0, o.toll)
    }

    @Test fun `whole card in one description plus nodes`() {
        val o = offer(Platform.BOLT, "45,00 lei (NET), 11 min • 3.5 km, 23 min • 6.2 km, Acceptă", "45,00 lei (NET)", "11 min • 3.5 km", "Strada A 1", "23 min • 6.2 km", "Strada B 2", "Acceptă")
        assertEquals(Leg(11, 3.5), o.pickup); assertEquals(Leg(23, 6.2), o.trip)
    }

    @Test fun `ocr confusions are repaired and flagged`() {
        val o = offer(Platform.UBER, "UberX", "2O,50 RON", "La l2 mln. (3.O km) distanta", "Cursa: 1O min. (8.2 km)", "Accepta", src = Source.OCR)
        assertEquals(20.5, o.fare); assertEquals(Leg(12, 3.0), o.pickup); assertEquals(Leg(10, 8.2), o.trip); assertTrue(Issue.CORRECTED in o.issues)
    }

    @Test fun `real ocr output, lone l is a one`() {
        val o = offer(Platform.UBER, "MILITARI", "CO", "00:37", "l 5G 33", "uberX", "X", "28,25 RON", "* 5,00 Câştig net (fără comisionul Uber)", "La 25 min. (21.5 km) distantă",
            "DJ412A 5, Popeşti", "Cursă: l min (0.2 km)", "DJ412A 900, Popeşti", "Potrivire", src = Source.OCR)
        assertEquals(Leg(25, 21.5), o.pickup); assertEquals(Leg(1, 0.2), o.trip)
    }

    @Test fun `real ocr output, ambiguous digit picks the possible value and asks to verify`() {
        val o = offer(Platform.UBER, "30 m", "Piața Victoriei", "2 UberX Exclusivă", "X", "23,96 RON", "* 4,92", "Câştig net (färă comisionul Uber)", "La 7 min. (4.4 km) distantă",
            "Calea Exemplului 133, Bucureşti", "Cursă: 22 min. (11l.8 km)", "Bulevardul Probei l18,", "Bucureşti", src = Source.OCR)
        assertEquals(Leg(22, 11.8), o.trip); assertTrue(Issue.SUSPECT in o.issues)
    }

    @Test fun `impossible speed is suspect`() =
        assertTrue(Issue.SUSPECT in offer(Platform.UBER, "20 RON", "La 5 min. (2 km) distanță", "Cursă: 10 min. (82 km)", "Acceptă").issues)

    @Test fun `screens that are not offers`() {
        assertEquals(Reading.Nothing(Why.EMPTY), read(Platform.BOLT))
        assertEquals(Reading.Nothing(Why.NOT_AN_OFFER), read(Platform.BOLT, "Câștiguri azi", "212,50 lei", "Intră online", "12 min • 4 km"))
        assertEquals(Reading.Nothing(Why.NOT_AN_OFFER), read(Platform.UBER, "Te-ai deconectat", "Ore de vârf la aeroportul OTP"))
        assertEquals(Reading.Nothing(Why.NO_LEGS), read(Platform.BOLT, "45,00 lei (NET)", "Acceptă"))
        assertEquals(Reading.Nothing(Why.NO_PRICE), read(Platform.BOLT, "4 min • 2 km", "Acceptă"))
        assertEquals(Reading.OnTrip, read(Platform.BOLT, "Am ajuns", "4 min • 2 km", "25,00 lei"))
    }

    @Test fun `money formats`() {
        for ((s, v) in listOf("12,21" to 12.21, "1.017,70" to 1017.7, "4,286.36" to 4286.36, "1 713,08" to 1713.08, "45" to 45.0, "45,5" to 45.5, "1.500" to 1500.0))
            assertEquals(v, OfferParser.money(s), s)
    }

    @Test fun `random offers round trip and garbage never throws`() {
        val r = Random(7)
        repeat(3000) {
            val fare = r.nextInt(300, 200000) / 100.0
            val p = Leg(r.nextInt(1, 40), r.nextInt(1, 300) / 10.0); val t = Leg(r.nextInt(1, 300), r.nextInt(1, 3000) / 10.0)
            val s = "%,.2f".format(java.util.Locale.GERMANY, fare)
            val time = if (t.min >= 60) "${t.min / 60} h ${t.min % 60} min" else "${t.min} min"
            val o = offer(Platform.BOLT, "$s lei (NET, taxe incluse)", "${p.min} min • ${p.km} km", "Strada A 1", "$time • ${t.km} km", "Strada B 2", "Acceptă")
            assertEquals(fare, o.fare); assertEquals(p, o.pickup); assertEquals(t, o.trip)
        }
        val bits = listOf("12", "min", "km", "lei", "•", "(", ")", ",", ".", "h", "Acceptă", "\n", "3.5", "RON", "La", "Cursă:", "x", "oprire", "999999999999", "|", "$", "")
        repeat(20000) { OfferParser.parse(Platform.entries.random(r), List(r.nextInt(12)) { List(r.nextInt(6)) { bits.random(r) }.joinToString(if (r.nextBoolean()) " " else "") }, Source.entries.random(r)) }
    }

    @Test fun `a block name is not a price`() {
        val r = OfferParser.parse(Platform.BOLT, listOf("30,00 lei (NET)", "4 min • 1.6 km", "Strada X, bl. R12", "17 min • 9.2 km", "Calea Y, Timișoara", "Acceptă")) as Reading.Found
        assertEquals("RON", r.offer.currency); assertEquals(10.8, r.offer.totalKm!!, 1e-9)
    }

    @Test fun `unexplained extra legs are not trusted`() {
        val r = OfferParser.parse(Platform.BOLT, listOf("30,00 lei (NET)", "4 min • 1.6 km", "Strada X", "7 min • 3.2 km", "Strada Y", "9 min • 4.0 km", "Strada Z", "Acceptă")) as Reading.Found
        assertTrue(Issue.SUSPECT in r.offer.issues)
    }
}
