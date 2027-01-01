package com.irvingguerra.litedash.feature.obd

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Elm327Test {
    /** Adaptador falso: como uno real, contesta [reply] solo después de recibir un comando. */
    private fun elm(reply: String) = Elm327(object : ElmLink {
        private var answer = ByteArrayInputStream(ByteArray(0))
        override val input = object : java.io.InputStream() {
            override fun read() = answer.read()
            override fun available() = answer.available()
        }
        override val output = object : java.io.OutputStream() {
            override fun write(b: Int) {
                if (b == '\r'.code) answer = ByteArrayInputStream(reply.toByteArray())
            }
        }
        override fun close() {}
    })

    /**
     * Adaptador falso que contesta según el comando ([answer] null = calla) y un reloj falso (así un
     * comando sin respuesta expira sin esperar de verdad).
     */
    private class Scripted(private val answer: (String) -> String?) : ElmLink {
        val sent = mutableListOf<String>()
        private var reply = ByteArrayInputStream(ByteArray(0))
        private val line = StringBuilder()
        override val input = object : java.io.InputStream() {
            override fun read() = reply.read()
            override fun available() = reply.available()
        }
        override val output = object : java.io.OutputStream() {
            override fun write(b: Int) {
                if (b != '\r'.code) return run { line.append(b.toChar()) }
                val cmd = line.toString().also { line.clear() }
                sent += cmd
                reply = ByteArrayInputStream((answer(cmd) ?: "").toByteArray())
            }
        }
        override fun close() {}
        private var clock = 0L
        // El reloj solo avanza cuando ya no hay nada que leer (si no, expiraría a media respuesta).
        fun elm() = Elm327(this, now = { if (reply.available() == 0) clock += 1_000; clock })
    }

    /**
     * Adaptador falso con tiempo, como el ELM: atiende un comando a la vez (el siguiente espera a que acabe el
     * anterior) y cada pedazo de su respuesta llega a los ms indicados desde que lo empezó a atender.
     */
    private class Timed(private val script: (String) -> List<Pair<Long, String>>) : ElmLink {
        var clock = 0L
        val sent = mutableListOf<String>()
        private var busyUntil = 0L
        private val pending = java.util.TreeMap<Long, StringBuilder>()
        private val line = StringBuilder()
        private fun ready() = pending.headMap(clock, true).values.sumOf { it.length }
        private fun pop(): Int {
            val first = pending.firstEntry()
            val c = first.value[0]
            first.value.deleteCharAt(0)
            if (first.value.isEmpty()) pending.remove(first.key)
            return c.code
        }
        override val input = object : java.io.InputStream() {
            override fun read() = if (ready() > 0) pop() else -1
            override fun available() = ready()
        }
        override val output = object : java.io.OutputStream() {
            override fun write(b: Int) {
                if (b != '\r'.code) return run { line.append(b.toChar()) }
                val cmd = line.toString().also { line.clear() }
                sent += cmd
                val begin = maxOf(clock, busyUntil)
                busyUntil = begin
                for ((at, text) in script(cmd)) {
                    pending.getOrPut(begin + at) { StringBuilder() }.append(text)
                    busyUntil = maxOf(busyUntil, begin + at)
                }
            }
        }
        override fun next(waitMs: Long): Int? {
            val first = pending.firstEntry()
            if (first != null && first.key <= clock + waitMs) {
                clock = maxOf(clock, first.key)
                return pop()
            }
            clock += waitMs
            return null
        }
        override fun close() {}
        fun elm() = Elm327(this, now = { clock })
    }

    /** Un ELM que contesta todo bien (en 10 ms) salvo lo que diga [special]. */
    private fun timedElm(special: (String) -> List<Pair<Long, String>>?) = Timed { cmd ->
        special(cmd) ?: when (cmd) {
            "ATI" -> listOf(10L to "ELM327 v1.5\r>")
            "0100" -> listOf(50L to "41 00 BE 1F A8 13\r>")
            else -> listOf(10L to "OK\r>")
        }
    }

    @Test fun reportE48743_los_pids_soportados_suman_todas_las_computadoras() {
        // RAV4: la caja contesta antes que el motor; con solo el primer renglón faltaban 0B, 0F, 11…
        val e = Scripted { cmd ->
            when (cmd) {
                "0100" -> "410088180001\r4100BE3EB813\r>"
                "0120" -> "7E906412080000000\r7E8064120A0000000\r>"
                else -> "NO DATA\r>"
            }
        }.elm()
        val pids = e.supportedPids()
        assertTrue(pids.containsAll(listOf(0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0F, 0x11, 0x20, 0x21, 0x23)))
        assertFalse(0x10 in pids)
        // Una sola computadora: igual que siempre.
        assertArrayEquals(intArrayOf(0xBE, 0x1F, 0xA8, 0x13), supportBits("4100", listOf("4100BE1FA813")))
        assertNull(supportBits("4100", listOf("NODATA")))
    }

    @Test fun silenceToTheCodesIsNotNoCodes() {
        for (reply in listOf("NO DATA\r\r>", "7F 03 11\r\r>", "?\r\r>")) assertNull(reply, Scripted { reply }.elm().storedCodes())
        for (reply in listOf("43 00\r\r>", "4300\r4300\r\r>", "7E8 02 43 00\r\r>", "43 00 00 00 00 00 00\r\r>")) {
            assertEquals(reply, emptyList<String>(), Scripted { reply }.elm().storedCodes())
        }
        assertEquals(listOf("P0420"), Scripted { "43010420\r\r>" }.elm().storedCodes())
        // Cuántos dice tener el motor: los de todas las computadoras.
        assertEquals(1, readinessOf(listOf("410100040000", "410181076504"))!!.codeCount)
        assertEquals(0, readinessOf(listOf("410100040000", "410100076504"))!!.codeCount)
    }

    @Test fun audit12A1_theFaultLightCountsFromAnyComputer() {
        // Como el RAV4 del E48743: la caja (luz apagada, un monitor) contesta antes que el motor (luz prendida).
        val both = readinessOf(listOf("410100040000", "410181076504"))!!
        assertTrue(both.mil)
        assertEquals(parseReadiness(intArrayOf(0x81, 0x07, 0x65, 0x04)), both)
        // La luz solo en la caja: también se avisa, con los monitores del motor.
        val gearbox = Scripted { "7EA06410181040000\r7E806410100076504\r>" }.elm().readiness()!!
        assertTrue(gearbox.mil)
        assertEquals(parseReadiness(intArrayOf(0x00, 0x07, 0x65, 0x04))!!.monitors, gearbox.monitors)
        // Ninguna: apagada.
        assertFalse(readinessOf(listOf("410100040000", "410100076504"))!!.mil)
    }

    @Test fun audit12A1_oneComputerReadsTheSame() {
        for (reply in listOf("410181076504\r>", "410100076504\r>", "4101810765\r>", "NO DATA\r>", "7E806410181076504\r>")) {
            assertEquals(reply, elm(reply).pid(0x01)?.let(::parseReadiness), elm(reply).readiness())
        }
        // La respuesta de otro PID (un ">" tardío) se tira y se resincroniza, como en los demás datos.
        val late = timedElm { if (it == "0101") listOf(10L to "410C1AF8\r>") else null }
        val e = late.elm()
        assertNull(e.readiness())
        assertEquals(1, e.resyncs)
    }

    @Test fun atz_lento_no_da_un_falso_el_auto_no_contesta() {
        // Clon que tarda 5 s en mandar su versión: su ">" tardío ya no desfasa la preparación.
        val link = timedElm { if (it == "ATZ") listOf(5_000L to "\r\rELM327 v1.5\r\r>") else null }
        val e = link.elm()
        e.init()
        assertTrue(e.firstReply.any { it.contains("4100") })
        assertEquals(1, link.sent.count { it == "0100" })
    }

    @Test fun clon_que_no_contesta_atz_sigue_conectando() {
        val link = timedElm { if (it == "ATZ") emptyList() else null }
        assertEquals("", link.elm().init())
    }

    @Test fun aScannerThatHangsUpOnResetIsGreetedWithoutIt() {
        // Wi-Fi barato: cierra la conexión con "ATZ". Dos veces y ya no se le reinicia; los demás siguen con ATZ.
        var saved: String? = null
        val cuts = ResetCuts({ saved }) { saved = it }
        fun connect(scanner: String, hangsUpOn: String?): List<String> {
            val link = timedElm { null }
            val closing = object : ElmLink by link {
                override fun next(waitMs: Long) = if (link.sent.lastOrNull() == hangsUpOn) -1 else link.next(waitMs)
            }
            val e = Elm327(closing, now = { link.clock })
            try {
                e.init(reset = cuts.reset(scanner))
            } catch (x: ObdException) {
                assertEquals(ObdError.CONNECTION_LOST, x.kind)
            }
            cuts.tried(scanner, e.cutAtHello)
            return link.sent
        }
        assertEquals(listOf("ATZ"), connect("wifi a", "ATZ"))
        // Uno que sí conecta entre medio borra la cuenta: un corte suelto no dice nada del escáner.
        assertEquals("ATZ", connect("wifi a", null).first())
        assertEquals(listOf("ATZ"), connect("wifi a", "ATZ"))
        assertEquals(listOf("ATZ"), connect("wifi a", "ATZ"))
        assertEquals(listOf("ATI", "ATD", "ATE0"), connect("wifi a", "ATZ").take(3))
        assertEquals("ATZ", connect("wifi b", null).first())
        // Si tampoco aguanta sin reiniciar, no era eso: se vuelve a lo de siempre.
        assertEquals(listOf("ATI"), connect("wifi a", "ATI"))
        assertEquals("ATZ", connect("wifi a", null).first())
        // Un corte más adelante (el auto se apagó a media preparación) no cuenta.
        repeat(3) { connect("wifi a", "ATE0") }
        assertEquals("ATZ", connect("wifi a", null).first())
    }

    @Test fun primer_0100_desfasado_se_pregunta_otra_vez() {
        // Llegó un "OK" viejo en vez de la respuesta: antes era "el auto no contesta".
        var n = 0
        val link = timedElm { if (it == "0100" && n++ == 0) listOf(10L to "OK\r>") else null }
        link.elm().init()
        assertEquals(listOf("0100", "ATI", "0100"), link.sent.takeLast(3))
    }

    @Test fun buscando_protocolo_espera_mas() {
        // Auto K-line: "SEARCHING..." y la respuesta a los 5 s; antes expiraba a los 3 y se interrumpía.
        val link = timedElm { if (it == "010D") listOf(0L to "SEARCHING...\r", 5_000L to "41 0D 3C\r>") else null }
        assertArrayEquals(intArrayOf(0x3C), link.elm().pid(0x0D))
        // Sin ese aviso, el plazo de siempre.
        val quiet = timedElm { if (it == "010D") listOf(5_000L to "41 0D 3C\r>") else null }
        try {
            quiet.elm().pid(0x0D)
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
    }

    @Test fun aLongSearchIsNoticedOnceWithoutCuttingIt() {
        // Motor recién apagado: "SEARCHING..." y a los 6 s no conecta. A los 3 s se avisa (los medidores se vacían) y se
        // sigue esperando: cortarlo interrumpe a un auto K-line que sí va a contestar.
        val off = timedElm { if (it == "010D") listOf(0L to "SEARCHING...", 6_000L to "\rUNABLE TO CONNECT\r>") else null }
        val at = mutableListOf<Long>()
        assertNull(off.elm().pid(0x0D) { at += off.clock })
        assertEquals(listOf(3_000L), at)
        assertEquals(listOf("010D"), off.sent)
        val slow = timedElm { if (it == "010D") listOf(0L to "BUS INIT: ...", 4_000L to "OK\r41 0D 3C\r>") else null }
        var notices = 0
        assertArrayEquals(intArrayOf(0x3C), slow.elm().pid(0x0D) { notices++ })
        assertEquals(1, notices)
    }

    @Test fun quickSearchesAndSilentAdaptersAreNotNoticed() {
        // Buscar poco no vacía nada; un clon que no manda su ">" tampoco (ese dato falta solo, como siempre).
        val quick = timedElm { if (it == "010D") listOf(0L to "SEARCHING...\r", 2_500L to "41 0D 3C\r>") else null }
        assertArrayEquals(intArrayOf(0x3C), quick.elm().pid(0x0D) { fail() })
        val mute = timedElm { if (it == "010D") listOf(10L to "41 0D 3C\r") else null }
        try {
            mute.elm().pid(0x0D) { throw AssertionError("aviso de más") }
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
    }

    @Test fun comando_sin_respuesta_expira_con_su_tipo() {
        val e = Scripted { null }.elm()
        try {
            e.command("ATZ")
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
    }

    @Test fun el_auto_que_no_contesta_se_dice_aparte() {
        val e = Scripted { if (it == "0100") "UNABLE TO CONNECT\r>" else "OK\r>" }.elm()
        try {
            e.init()
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.CAR_SILENT, x.kind)
            assertEquals("UNABLETOCONNECT", x.message)
        }
    }

    @Test fun modulo_restaura_siempre_y_corta_al_primer_no() {
        val link = Scripted { cmd ->
            when (cmd) {
                "2123" -> "6123AABB\r>"
                "2126" -> "7F2131\r>"
                "2124" -> null // el adaptador se queda callado
                else -> "OK\r>"
            }
        }
        val replies = link.elm().module(listOf("ATSH600"), listOf("2123", "2126", "2124"), listOf("ATSH7DF", "ATCRA"))
        assertEquals(2, replies.size)
        assertArrayEquals(intArrayOf(0xAA, 0xBB), replies[0])
        assertNull(replies[1])
        assertEquals(listOf("ATSH600", "2123", "2126", "ATSH7DF", "ATCRA"), link.sent)
        // Aunque una petición falle, el motor queda como estaba.
        val silent = Scripted { if (it == "2123") null else "OK\r>" }
        try {
            silent.elm().module(listOf("ATSH600"), listOf("2123"), listOf("ATSH7DF"))
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
        assertEquals("ATSH7DF", silent.sent.last())
    }

    @Test fun modulo_que_expira_resincroniza_y_restaura_el_encabezado() {
        // La petición expira; el primer ATSH7DF llega cuando el ELM aún estaba ocupado ("?"): se repite.
        var restores = 0
        val link = Scripted { cmd ->
            when (cmd) {
                "22C00B" -> null
                "ATSH7DF" -> if (restores++ == 0) "?\r>" else "OK\r>"
                else -> "OK\r>"
            }
        }
        try {
            link.elm().module(listOf("ATSH750"), listOf("22C00B"), listOf("ATSH7DF", "ATCRA"))
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
        assertEquals(listOf("ATSH750", "22C00B", "ATI", "ATSH7DF", "ATI", "ATSH7DF", "ATCRA"), link.sent)
    }

    /** Auditoría 1.12.1: tras una receta de otra red, lo que no quedó al regresar al motor se repite antes del siguiente PID. */
    @Test fun restauracion_de_otra_red_que_falla_se_repite_antes_del_siguiente_pid() {
        var protocol = 0
        val link = Scripted { cmd ->
            when (cmd) {
                // El adaptador no toma el regreso al protocolo del motor las dos primeras veces.
                "ATSP7" -> if (protocol++ < 2) "?\r>" else "OK\r>"
                "2240B1" -> "6240B10906\r>"
                "010D" -> "410D32\r>"
                else -> "OK\r>"
            }
        }
        val elm = link.elm()
        elm.module(listOf("ATSPB"), listOf("2240B1"), listOf("ATSP7", "ATCP18", "ATSHDB33F1"), strict = true)
        assertEquals(listOf("ATSPB", "2240B1", "ATSP7", "ATI", "ATSP7", "ATCP18", "ATSHDB33F1"), link.sent)
        link.sent.clear()
        assertEquals(0x32, elm.pid(0x0D)!![0])
        assertEquals(listOf("ATSP7", "010D"), link.sent)
        // Una sola vez: el siguiente PID ya no manda nada de más.
        link.sent.clear()
        elm.pid(0x0D)
        assertEquals(listOf("010D"), link.sent)
    }

    /** Las recetas de la red del motor quedan como estaban: una orden que el clon nunca toma no se repite en cada PID. */
    @Test fun restauracion_de_la_misma_red_no_deja_pendientes() {
        val link = Scripted { cmd -> if (cmd == "ATCEA") "?\r>" else if (cmd == "010D") "410D32\r>" else "6240B10906\r>" }
        val elm = link.elm()
        elm.module(listOf("ATSH750"), listOf("2240B1"), listOf("ATSH7DF", "ATCEA"))
        link.sent.clear()
        elm.pid(0x0D)
        assertEquals(listOf("010D"), link.sent)
    }

    private val gearbox = OwnPid("Transmisión", "22F40D", "A-40", "°C")

    @Test fun audit03A3_anUnansweredOwnQuestionIsTheCarsSilence() {
        val link = Scripted { cmd -> if (cmd == "ATI") "ELM327 v1.5\r>" else null }
        val result = link.elm().own(gearbox, "22F40D", 5_000)
        assertTrue(result is OwnResult.Silent)
        assertEquals(listOf("22F40D", "ATI"), link.sent)
        // Si el adaptador tampoco contesta, sí es la conexión.
        assertTrue(Scripted { null }.elm().own(gearbox, "22F40D", 5_000) is OwnResult.Unavailable)
    }

    @Test fun audit03A8_anOwnQuestionRepeatsThePendingRestoreFirst() {
        var takes = false
        val link = Scripted { cmd ->
            when (cmd) {
                "ATSP7" -> if (takes) "OK\r>" else "?\r>"
                "22F40D" -> "62F40D5A\r>"
                "ATI" -> "ELM327 v1.5\r>"
                else -> "OK\r>"
            }
        }
        val elm = link.elm()
        elm.module(listOf("ATSH750"), emptyList(), listOf("ATSP7"), strict = true)
        takes = true
        link.sent.clear()
        assertEquals(50f, (elm.own(gearbox, "22F40D", 5_000) as OwnResult.Value).value)
        assertEquals(listOf("ATSP7", "22F40D"), link.sent)
    }

    @Test fun voltaje_del_adaptador_perdido_no_se_traga() {
        // Antes un runCatching lo volvía null y la caída nunca se notaba.
        try {
            Scripted { null }.elm().voltage()
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
        assertEquals(12.6f, Scripted { "12.6V\r>" }.elm().voltage())
    }

    /** Responde a cada "010D" con lo que sigue de [replies] (null = calla); "ATI" según [ati]. */
    private fun clone(replies: List<String?>, ati: String? = "ELM327 v1.5\r>"): Scripted {
        var n = 0
        return Scripted { cmd -> if (cmd == "ATI") ati else replies[n++] }
    }

    @Test fun un_prompt_perdido_resincroniza_y_sigue() {
        // El clon manda los datos pero no su ">": antes eran 3 s y una falla; ahora además se limpia la entrada.
        val link = clone(listOf("410D3C\r", "410D3C\r>"))
        val e = link.elm()
        val guard = ReadGuard(e)
        assertNull(guard.ask { e.pid(0x0D) })
        assertArrayEquals(intArrayOf(0x3C), guard.ask { e.pid(0x0D) })
        assertEquals(listOf("010D", "ATI", "010D"), link.sent)
        assertEquals(1, e.resyncs)
    }

    @Test fun se_corta_a_la_tercera_falla_seguida() {
        val e = clone(listOf(null, null, null)).elm()
        val guard = ReadGuard(e)
        assertNull(guard.ask { e.pid(0x0D) })
        assertNull(guard.ask { e.pid(0x0D) })
        try {
            guard.ask { e.pid(0x0D) }
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
    }

    @Test fun si_tampoco_contesta_ati_cuenta_otra_falla() {
        // Adaptador callado de verdad: PID (1) + ATI (2) + PID (3) = perdido, sin esperar una vuelta más.
        val e = clone(listOf(null, null), ati = null).elm()
        val guard = ReadGuard(e)
        assertNull(guard.ask { e.pid(0x0D) })
        try {
            guard.ask { e.pid(0x0D) }
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.ADAPTER_SILENT, x.kind)
        }
    }

    @Test fun no_data_no_es_falla() {
        // Alternando silencio y "NO DATA" la cuenta vuelve a cero: el enlace contesta, ese dato no está.
        val replies = List(10) { if (it % 2 == 0) null else "NO DATA\r>" }
        val e = clone(replies).elm()
        val guard = ReadGuard(e)
        repeat(10) { assertNull(guard.ask { e.pid(0x0D) }) }
    }

    @Test fun respuesta_de_otro_pid_se_descarta_y_resincroniza() {
        // Un ">" tardío desfasa la entrada: llega la de 010C cuando se pidió 010D.
        val link = clone(listOf("410C1AF8\r>"))
        val e = link.elm()
        assertNull(e.pid(0x0D))
        assertEquals(listOf("010D", "ATI"), link.sent)
        // "NO DATA", "?" o "STOPPED" no son desfase: no se resincroniza.
        val quiet = clone(listOf("NO DATA\r>", "?\r>", "STOPPED\r>", "UNABLE TO CONNECT\r>", "CAN ERROR\r>", "BUS INIT: ...ERROR\r>"))
        val q = quiet.elm()
        repeat(6) { assertNull(q.pid(0x0D)) }
        assertEquals(0, q.resyncs)
    }

    @Test fun respuesta_de_otro_pid_con_encabezado() {
        // Clon que deja "7E8 06": el desfase también se nota (antes solo con renglones que empezaban en "41").
        val link = clone(listOf("7E806410C1AF80000\r>"))
        assertNull(link.elm().pid(0x0D))
        assertEquals(listOf("010D", "ATI"), link.sent)
    }

    @Test fun enlace_cerrado_no_intenta_resincronizar() {
        // Socket muerto: lo de siempre (cuenta y a la tercera se corta), sin mandar ATI a un enlace que ya no está.
        val sent = mutableListOf<String>()
        val dead = Elm327(object : ElmLink {
            override val input = object : java.io.InputStream() {
                override fun read() = -1
                override fun available() = 0
            }
            override val output = object : java.io.OutputStream() {
                private val line = StringBuilder()
                override fun write(b: Int) {
                    if (b == '\r'.code) sent += line.toString().also { line.clear() } else line.append(b.toChar())
                }
            }
            override fun next(waitMs: Long): Int = -1
            override fun close() {}
        })
        val guard = ReadGuard(dead)
        assertNull(guard.ask { dead.pid(0x0D) })
        assertNull(guard.ask { dead.pid(0x0D) })
        try {
            guard.ask { dead.pid(0x0D) }
            fail()
        } catch (x: ObdException) {
            assertEquals(ObdError.CONNECTION_LOST, x.kind)
        }
        assertEquals(listOf("010D", "010D", "010D"), sent)
    }

    @Test fun limpia_eco_y_espacios() {
        assertEquals(listOf("410D3C"), elm("010D\r41 0D 3C\r\r>").command("010D"))
    }

    @Test fun lee_velocidad_y_rpm() {
        assertEquals(60f, Pids.first { it.code == 0x0D }.decode(elm("410D3C\r>").pid(0x0D)!!))
        assertEquals(2700f, Pids.first { it.code == 0x0C }.decode(elm("410C2A30\r>").pid(0x0C)!!))
    }

    @Test fun pids_soportados() {
        // BE1FA813: 01,03,04,05,06,07,0C,0D,0E,0F,10,11,13,15,1C,1F,20
        val s = elm("4100BE1FA813\r>").supportedPids()
        assertTrue(0x0C in s && 0x0D in s && 0x05 in s && 0x20 in s)
        assertFalse(0x02 in s)
    }

    @Test fun codigos_en_can_con_cuenta() {
        assertEquals(listOf("P0133", "P0420"), parseTroubleCodes("03", listOf("430201330420")))
    }

    @Test fun codigos_en_protocolo_viejo() {
        // Sin byte de cuenta: siempre tres pares por renglón.
        assertEquals(listOf("P0301", "C0300"), parseTroubleCodes("03", listOf("43030143000000")))
    }

    @Test fun codigos_en_varias_tramas() {
        // Cuatro códigos no caben en una trama CAN: antes solo salían los dos primeros.
        val lines = listOf("00A", "0:430401330420", "1:01710300AAAAAA")
        assertEquals(listOf("P0133", "P0420", "P0171", "P0300"), parseTroubleCodes("03", lines))
    }

    @Test fun codigos_y_vin_con_encabezados() {
        // Clon que deja "7E8" + largo: antes decía "sin códigos" con la luz prendida.
        assertEquals(listOf("P0133", "P0420"), parseTroubleCodes("03", listOf("7E806430201330420")))
        assertEquals(emptyList<String>(), parseTroubleCodes("03", listOf("7E8024300")))
        assertEquals(
            listOf("P0133", "P0420", "P0171", "P0300"),
            parseTroubleCodes("03", listOf("7E8100A430401330420", "7E82101710300AAAAAA")),
        )
        val vin = listOf("7E81014490201314731", "7E8214A433534343452", "7E82237323532333637")
        assertEquals("1G1JC5444R7252367", parseVin(vin))
    }

    @Test fun vin_en_varios_renglones() {
        val lines = listOf("014", "0:490201314731", "1:4A433534343452", "2:37323532333637")
        assertEquals("1G1JC5444R7252367", parseVin(lines))
    }

    @Test fun monitores() {
        val r = parseReadiness(intArrayOf(0x81, 0x07, 0x65, 0x04))!!
        assertTrue(r.mil)
        assertFalse(r.monitors.first { it.name == MonitorName.EVAP }.complete)
        assertTrue(r.monitors.first { it.name == MonitorName.CATALYST }.complete)
    }

    @Test fun describe_codigos() {
        meaning("P0303").let { assertEquals(R.string.code_misfire, it.text); assertEquals(3, it.cylinder) }
        assertEquals(R.string.code_p0420, meaning("P0420").text)
        meaning("P1234").let { assertEquals(R.string.code_system_fuel_air, it.text); assertTrue(it.maker) }
        assertEquals(R.string.code_system_network, meaning("U0073").text)
    }

    @Test fun codigos_de_la_marca_segun_sae() {
        for (c in listOf("P1234", "P3000", "P3399", "B1001", "C2100", "U1000")) assertTrue(c, isMakerCode(c))
        // P2xxx y P34xx–P39xx son genéricos (antes salían "de la marca"), igual U0/U3.
        for (c in listOf("P0420", "P2096", "P2187", "P3400", "P3999", "B0001", "U0100", "U3000")) assertFalse(c, isMakerCode(c))
        assertFalse(meaning("P2096").maker)
    }

    @Test fun vin_sin_simbolos_de_relleno() {
        // Un ":" (0x3A) de relleno al final ya no se cuela en los últimos 17.
        val lines = listOf("015", "0:490201314731", "1:4A433534343452", "2:373235323336373A")
        assertEquals("1G1JC5444R7252367", parseVin(lines))
    }

    @Test fun modulo_en_una_trama() =
        assertArrayEquals(intArrayOf(0x1A, 0x2B), parseModuleReply("22C00B", listOf("62C00B1A2B")))

    @Test fun modulo_en_varias_tramas() =
        assertArrayEquals(intArrayOf(1, 2, 3, 4, 5, 6, 7, 8), parseModuleReply("2130", listOf("00A", "0:61300102030405", "1:060708")))

    @Test fun modulo_que_dice_que_no() {
        assertNull(parseModuleReply("22C00B", listOf("7F2231")))
        assertNull(parseModuleReply("22C00B", listOf("NODATA")))
    }

    @Test fun clon_que_deja_encabezados() {
        // CAN 11 bits sin quitar "7E8 06": antes los medidores no leían nada (solo el voltaje del adaptador).
        assertEquals(2700f, Pids.first { it.code == 0x0C }.decode(elm("7E804410C2A30\r>").pid(0x0C)!!))
        val s = elm("7E8064100BE1FA813\r>").supportedPids()
        assertTrue(0x0C in s && 0x0D in s && 0x20 in s)
        // CAN 29 bits y protocolos viejos (suma al final).
        assertEquals("3C", afterHead("410D", listOf("18DAF11003410D3C")))
        assertEquals("1AF8", afterHead("410C", listOf("486B10410C1AF8C3")))
    }

    @Test fun lo_normal_no_cambia() {
        assertEquals("3C", afterHead("410D", listOf("410D3C")))
        assertNull(afterHead("410D", listOf("NODATA")))
        assertNull(afterHead("410D", listOf("UNABLETOCONNECT")))
        assertNull(afterHead("410D", listOf("STOPPED")))
    }
}
