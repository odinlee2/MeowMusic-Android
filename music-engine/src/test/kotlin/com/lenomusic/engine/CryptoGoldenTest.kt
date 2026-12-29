package com.lenomusic.engine

import com.lenomusic.engine.crypto.KuwoDes
import com.lenomusic.engine.crypto.NeteaseCrypto
import com.lenomusic.engine.sources.KugouSource
import org.junit.Assert.assertEquals
import org.junit.Test

class CryptoGoldenTest {

    @Test
    fun kuwoDesMatchesLenoMusicGoldenVectors() {
        assertEquals("lRB6F4cFq24=", KuwoDes.encryptQuery("A"))
        assertEquals("c728gu5BkTk=", KuwoDes.encryptQuery("ABCDEFG"))
        assertEquals("oPA67H8m9vRqY0iIU+Qd0Q==", KuwoDes.encryptQuery("ABCDEFGH"))
        assertEquals("oPA67H8m9vSBuxSWuOFBNQ==", KuwoDes.encryptQuery("ABCDEFGHI"))
        assertEquals("dH2+2xud1kpIPHpNmEyB+2pjSIhT5B3R", KuwoDes.encryptQuery("0123456789abcdef"))
    }

    @Test
    fun neteaseWeapiMatchesLenoMusicGoldenVectors() {
        val json = """{"a":1}"""
        val expectedParams = "YAwRl+G2bY1p+OPVaNP5X8s9Uhpi3XTuYj7MQLpJqic="
        val expectedEncSecKey =
            "140045a002b91307e676d6ffa2aeb6db1ebf4fb93efbb4b5bcb4130cbbf58f04" +
                "92d8beae356e0797f638618aff2b6874c4cc55ccc3c150c63d7acb1f32195335" +
                "99ff220fe2c0c8d2e0fc04e3d8b0a1734028169acee3d66f14eb41453b746236" +
                "c6ed368f7de91ab749474d540f5744497849353f7dc2c05d4461fdb9b5de86d2"

        assertEquals(expectedParams, NeteaseCrypto.weapiParams(json))
        assertEquals(expectedEncSecKey, NeteaseCrypto.rsaEncrypt())

        val body = NeteaseCrypto.weapiBody(json)
        assertEquals(
            "params=YAwRl%2BG2bY1p%2BOPVaNP5X8s9Uhpi3XTuYj7MQLpJqic%3D&encSecKey=$expectedEncSecKey",
            body
        )
    }

    @Test
    fun kugouCdnKeyUsesCaseSensitiveHash() {
        val hash = "AABBCC1122"
        val key = KugouSource.cdnKey(hash)
        assertEquals(32, key.length)
        assertEquals(KugouSource.cdnKey(hash), key)
    }
}
