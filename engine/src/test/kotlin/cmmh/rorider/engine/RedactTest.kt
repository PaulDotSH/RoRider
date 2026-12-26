package cmmh.rorider.engine

import kotlin.test.*

class RedactTest {
    @Test fun `hides addresses, keeps what the parser reads`() {
        assertEquals("xxxxxx xxxxxxxx 00, xxxxxxxxx", Redact.line("Strada Siliștii 27, București"))
        assertEquals("xxxxx • 0.0 ★", Redact.line("Maria • 5.0 ★"))
        for (s in listOf("1.017,70 lei (NET, taxe incluse)", "La 5 min. (2.3 km) distanță", "Cursă: 6 h 11 min. (424.6 km)", "Acceptă")) assertEquals(s, Redact.line(s))
    }
}
