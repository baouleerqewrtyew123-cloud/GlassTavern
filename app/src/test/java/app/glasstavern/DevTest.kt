package app.glasstavern

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

/** Версия 1.10.0: формат журнала, криптография и проверка запросов Developer Mode. Чистая логика, без Android. */
class DevTest {
    @Test fun logLineRoundTripKeepsMultilineText() {
        val e = LogEvent(1_700_000_000_123L, "chat-1", "user:p1", LogT.MSG_SENT, "строка 1\nстрока 2 | с чертой \\ и слэшем")
        val l = LogFmt.line(e)
        assertFalse(l.contains('\n'))
        assertEquals(e, LogFmt.parse(l))
    }

    @Test fun technicalEventsHaveEmptyIds() {
        val e = LogEvent(1_700_000_000_000L, "", "system", LogT.NET_LOST, "")
        assertEquals(e, LogFmt.parse(LogFmt.line(e)))
        assertEquals(e, LogFmt.parse(LogFmt.line(e).trimEnd()))   // хвостовой пробел потерян — всё равно читается
        assertNull(LogFmt.parse("# заголовок"))
    }

    @Test fun sealOpenAndTamper() {
        val admin = DevCrypto.genKeyPair()
        val blob = DevCrypto.seal("лог".toByteArray(), admin.pub)
        assertEquals("лог", String(DevCrypto.open(blob, admin.priv, admin.pub)!!))
        assertNull(DevCrypto.open(blob, DevCrypto.genKeyPair().let { it.priv }, DevCrypto.genKeyPair().pub))
        val bad = blob.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(DevCrypto.open(bad, admin.priv, admin.pub))
        val z = DevCrypto.gzip("abc".repeat(1000).toByteArray())
        assertEquals(3000, DevCrypto.gunzip(z)!!.size)
        assertNull(DevCrypto.gunzip(z, max = 100))
    }

    private fun cmd(admin: DevKeyPair, to: String, id: String, now: Long, kind: String = LK.SUB, exp: Long = now + DevRules.CMD_TTL) =
        DevProto.make(kind, DevProto.adminId(admin.pub), to, id, now, exp, "{}", "", admin)

    @Test fun commandChecks() {
        val admin = DevCrypto.genKeyPair()
        val now = 1_700_000_000_000L
        val e = cmd(admin, "client01", "cmd0001", now)
        assertEquals(DevProto.Check.NEW_ADMIN, DevProto.checkCmd(e, "client01", "", emptySet(), now))
        assertEquals(DevProto.Check.OK, DevProto.checkCmd(e, "client01", admin.pub, emptySet(), now))
        assertEquals(DevProto.Check.WRONG_TARGET, DevProto.checkCmd(e, "client02", admin.pub, emptySet(), now))
        assertEquals(DevProto.Check.REPLAY, DevProto.checkCmd(e, "client01", admin.pub, setOf("cmd0001"), now))
        assertEquals(DevProto.Check.KEY_MISMATCH, DevProto.checkCmd(e, "client01", DevCrypto.genKeyPair().pub, emptySet(), now))
        assertEquals(DevProto.Check.EXPIRED, DevProto.checkCmd(e, "client01", admin.pub, emptySet(), now + DevRules.CMD_TTL + DevRules.SKEW + 1))
        assertEquals(DevProto.Check.BAD_SIG, DevProto.checkCmd(e.copy(body = "{\"since\":1}"), "client01", admin.pub, emptySet(), now))
        assertEquals(DevProto.Check.MALFORMED, DevProto.checkCmd(cmd(admin, "client01", "cmd0002", now, kind = LK.HELLO), "client01", "", emptySet(), now))
        val other = DevCrypto.genKeyPair()
        assertEquals(DevProto.Check.BAD_SIG, DevProto.checkCmd(DevProto.sign(e.copy(pub = other.pub), other.priv), "client01", "", emptySet(), now))
    }

    @Test fun clientMessageChecks() {
        val c = DevCrypto.genKeyPair()
        val now = 1_700_000_000_000L
        val h = DevProto.make(LK.HELLO, "client01", "", "client01", now, 0, "{}", "", c)
        assertEquals(DevProto.Check.OK, DevProto.checkFromClient(h, "client01", "", now))
        assertEquals(DevProto.Check.OK, DevProto.checkFromClient(h, "client01", c.pub, now))
        assertEquals(DevProto.Check.KEY_MISMATCH, DevProto.checkFromClient(h, "client01", DevCrypto.genKeyPair().pub, now))
        assertEquals(DevProto.Check.MALFORMED, DevProto.checkFromClient(h, "client99", "", now))
        assertEquals(DevProto.Check.MALFORMED, DevProto.checkFromClient(h.copy(kind = LK.SUB), "client01", "", now))
    }

    @Test fun clientIdIsStableAndParsable() {
        val id = DevRules.newClientId()
        assertTrue(id.startsWith("gt") && id.length == 22)
        assertEquals(id, DevRules.canonClientId(DevRules.prettyClientId(id)))
        assertEquals(id, DevRules.canonClientId("  " + DevRules.prettyClientId(id).lowercase() + " "))
        assertNull(DevRules.canonClientId("hello")); assertNotNull(DevRules.canonClientId("c0123456789ab"))
        val dir = java.nio.file.Files.createTempDirectory("dev").toFile()
        val first = DevIdentity.ensure(dir, "")
        assertEquals(first, DevIdentity.ensure(dir, "gt00000000000000000000"))     // файл главнее
        val old = java.nio.file.Files.createTempDirectory("dev").toFile()
        assertEquals("c0123456789ab", DevIdentity.ensure(old, "c0123456789ab"))      // id из data.json у старых установок сохраняется
        assertEquals(id, DevRules.sanitize(DevCfg(clientId = id, clientName = "  x ")).clientId)
    }

    @Test fun channelCryptoRoundTripAndIsolation() {
        val admin = DevCrypto.genKeyPair()
        val env = cmd(admin, "gtaaaaaaaaaaaaaaaaaaaa", "cmd0001", 1_700_000_000_000L)
        val key = LinkCodec.key("gtaaaaaaaaaaaaaaaaaaaa")
        val frame = LinkCodec.seal(env, key)
        assertEquals(env, LinkCodec.open(frame, key))
        assertNull(LinkCodec.open(frame, LinkCodec.key("gtbbbbbbbbbbbbbbbbbbbb")))     // чужой Client ID
        assertNull(LinkCodec.open(frame.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }, key))
        assertNotEquals(LinkCodec.room("gtaaaaaaaaaaaaaaaaaaaa"), LinkCodec.room("gtbbbbbbbbbbbbbbbbbbbb"))
        assertFalse(LinkCodec.room("gtaaaaaaaaaaaaaaaaaaaa").contains("aaaaaaaa"))     // ID в имени комнаты не светится
    }

    @Test fun chunkerSplitsAndAssemblesInAnyOrder() {
        val frame = ByteArray(20_000) { (it * 7).toByte() }
        val parts = Chunker.split(frame, "m1", 3500)
        assertTrue(parts.size > 1 && parts.all { it.length < 4000 })
        val asm = Chunker.Assembler()
        var out: ByteArray? = null
        for (p in parts.reversed()) out = asm.add(p) ?: out
        assertArrayEquals(frame, out)
        assertNull(Chunker.Assembler().add("чужое сообщение")); assertNull(Chunker.Assembler().add("GT2|x|9|2|abc"))
    }

    @Test fun ntfyLinesAndFraming() {
        assertEquals("hi", NtfyLine.parse("""{"id":"a1","time":5,"event":"message","topic":"t","message":"hi"}""")?.message)
        assertNull(NtfyLine.parse("""{"id":"a1","event":"keepalive"}""")); assertNull(NtfyLine.parse("не json"))
        val buf = java.io.ByteArrayOutputStream()
        FrameIO.write(buf, byteArrayOf(1, 2, 3)); FrameIO.write(buf, byteArrayOf(9))
        val i = java.io.ByteArrayInputStream(buf.toByteArray())
        assertArrayEquals(byteArrayOf(1, 2, 3), FrameIO.read(i)); assertArrayEquals(byteArrayOf(9), FrameIO.read(i))
        try { FrameIO.read(java.io.ByteArrayInputStream(byteArrayOf(0x7f, 0, 0, 0))); fail() } catch (e: java.io.IOException) { }
    }

    @Test fun lanDiscoveryParsing() {
        assertEquals("room1", LanDisc.parseProbe(LanDisc.probe("room1"))); assertNull(LanDisc.parseProbe("GTHERE2|1"))
        assertEquals(47831, LanDisc.parseReply(LanDisc.reply(47831))); assertNull(LanDisc.parseReply("GTHERE2|99999"))
        assertEquals("192.168.1.5" to null, LanDisc.hostPort("192.168.1.5"))
        assertEquals("192.168.1.5" to 5000, LanDisc.hostPort(" 192.168.1.5:5000 "))
        assertNull(LanDisc.hostPort("a b")); assertNull(LanDisc.hostPort("host:99999")); assertNull(LanDisc.hostPort(""))
    }

    @Test fun liveDedupAndChunks() {
        val d = LiveDedup(0)
        val a = LogEvent(100, "", "system", LogT.APP_START, ""); val b = LogEvent(100, "", "system", LogT.APP_STOP, "")
        assertTrue(d.accept(a)); assertFalse(d.accept(a)); assertTrue(d.accept(b))      // одна миллисекунда, разные события
        assertTrue(d.accept(LogEvent(200, "", "system", LogT.NET_LOST, ""))); assertFalse(d.accept(a))
        val many = (1..50).map { LogEvent(it.toLong(), "c", "u", LogT.MSG_RECV, "x".repeat(100)) }
        val parts = EventChunks.split(many, 1000)
        assertTrue(parts.size > 1); assertEquals(50, parts.sumOf { LogFmt.parseAll(it).size })
    }

    @Test fun bridgeUrlsAndRelay() {
        assertTrue(DevRules.bridgeOk("https://ntfy.example.org")); assertFalse(DevRules.bridgeOk("ftp://x")); assertFalse(DevRules.bridgeOk("https://a b"))
        assertEquals("https://x.org", DevRules.bridgeUrl("https://x.org/")); assertEquals(DevRules.BRIDGE, DevRules.bridgeUrl("мусор"))
        assertTrue(RelayFtp(host = "203.0.113.5").ok); assertFalse(RelayFtp(host = "").ok); assertFalse(RelayFtp(host = "a b/c").ok)
        assertEquals(2121, RelayFtp(host = "h", port = 2121).toFtp().port)
        assertTrue(FtpTransport.fresh("%013d-abc.bin".format(System.currentTimeMillis()), System.currentTimeMillis()))
        assertFalse(FtpTransport.fresh("%013d-abc.bin".format(1L), System.currentTimeMillis()))
    }

    @Test fun otaRestoreDecision() {
        val rich = json.encodeToString(AppData(characters = listOf(Character(name = "A"), Character(name = "B"))))
        val poor = json.encodeToString(AppData())
        assertTrue(Ota.shouldRestoreData(null, rich)); assertTrue(Ota.shouldRestoreData("битый", rich))
        assertTrue(Ota.shouldRestoreData(poor, rich)); assertFalse(Ota.shouldRestoreData(rich, poor)); assertFalse(Ota.shouldRestoreData(rich, rich))
        assertFalse(Ota.shouldRestoreData(rich, null)); assertFalse(Ota.shouldRestoreData(rich, "битый"))
    }

    @Test fun retryOnlyTemporaryErrors() = runBlocking {
        var n = 0
        val r = DevNetRules.retry(3) { if (++n < 2) throw java.net.SocketTimeoutException("t") else "ok" }
        assertEquals("ok", r); assertEquals(2, n)
        var m = 0
        try { DevNetRules.retry(5) { m++; throw java.io.IOException("530 Login incorrect") } } catch (e: java.io.IOException) { }
        assertEquals(1, m)
    }

    @Test fun handshakeVersionAndLanHelpers() {
        val h = HelloBody(ver = "1.13.3", vc = 27, proto = DevRules.PROTO, sid = "s1", ack = true, lan = "192.168.1.5:47831")
        val hb = json.decodeFromString<HelloBody>(json.encodeToString(h))
        assertEquals("s1", hb.sid); assertTrue(hb.ack); assertEquals(DevRules.PROTO, hb.proto)
        val sub = SubBody(sid = "s1", ack = true, adminVc = 27, adminVer = "1.13.3")
        val sb = json.decodeFromString<SubBody>(json.encodeToString(sub))
        assertTrue(sb.ack); assertEquals("s1", sb.sid); assertEquals(27, sb.adminVc)
        assertTrue(DevRules.sameVersion(27, 27)); assertFalse(DevRules.sameVersion(27, 26)); assertFalse(DevRules.sameVersion(0, 0))
        assertTrue(LanDisc.sameSubnet("192.168.1.5", "192.168.1.77")); assertFalse(LanDisc.sameSubnet("192.168.1.5", "192.168.2.77"))
        assertFalse(LanDisc.sameSubnet("мусор", "192.168.1.77")); assertFalse(LanDisc.sameSubnet("192.168.1.5", "192.168.1"))
        assertEquals("192.168.1.5:47831", LanDisc.lanTarget("10.0.0.2:1,192.168.1.5:47831", listOf("192.168.1.8")))
        assertNull(LanDisc.lanTarget("10.0.0.2:1", listOf("192.168.1.8")))
        assertEquals("10.0.0.2", LanDisc.lanTarget("10.0.0.2", listOf("10.0.0.9")))
    }

    @Test fun filtersAndStats() {
        val ev = listOf(
            SrcEvent("a", LogEvent(100, "c1", "u", LogT.MSG_SENT, "привет мир")),
            SrcEvent("b", LogEvent(200, "c2", "u", LogT.NET_ERROR, "timeout")),
        )
        assertEquals(1, LogQuery(text = "МИР").apply(ev).size)
        assertEquals(1, LogQuery(client = "b").apply(ev).size)
        assertEquals(1, LogQuery(fromTs = 150).apply(ev).size)
        assertEquals(listOf(1, 1), LogStats.buckets(ev.map { it.e }, 100, 200, 2).toList())
        assertEquals("msg", LogT.category(LogT.MSG_RECV)); assertTrue(LogT.isErr(LogT.NET_ERROR))
    }
}
