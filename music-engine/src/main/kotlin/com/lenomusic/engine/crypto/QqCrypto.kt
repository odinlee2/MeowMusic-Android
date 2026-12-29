package com.lenomusic.engine.crypto

import com.lenomusic.engine.net.EngineHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Port of LenoMusic's qq_crypto.leno (QIMEI36 device registration & crypto primitives).
 */
object QqCrypto {
    private const val SECRET = "ZdJqM15EeO2zWc08"
    private const val APP_KEY = "0AND0HD6FE4HY80F"
    private const val PROXY_URL = "https://api.tencentmusic.com/tme/trpc/proxy"
    private const val PROXY_APPID = "qimei_qq_android"
    private const val PROXY_SIGN_SALT = "qimei_qq_androidpzAuCmaFAaFaHrdakPjLIEqKrGnSOOvH"
    private const val APP_VERSION = "20.9.0.8"
    private const val SDK_VERSION = "1.2.13.6"
    private const val HEX_CHARS = "0123456789abcdef"
    private const val DEVICE_TOKEN_KEY = "lvcwmSYVr2Axv1gn"
    private const val DEVICE_TOKEN_IV = "Zs0ntDqG2jyhKN0c"

    private val MODULUS = BigInteger(
        "c4231830a2eb5fc2827170641e79d80fec51bda9a22e4b4ab37d1f205a4ae44d9" +
            "28cda25879f66a3429051663312a127faf8a246bdaaf63918417e90d7c95b590" +
            "8aa6a2d0f852e4a6770294a548ac1c2fe8f1f252fb826f4ac86ab9a00e7ce47d" +
            "002a56e7c4b51eb889acc60ca6adbc9f72e81f4d31b1dd7464805264530ab1d",
        16
    )
    private val PUB_EXP = BigInteger.valueOf(65537L)
    const val FALLBACK_Q36 = "6c9d3cd110abca9b16311cee10001e717614"

    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    private fun randomStr(len: Int, alphabet: String): String = buildString(len) {
        repeat(len) { append(alphabet[random.nextInt(alphabet.length)]) }
    }

    fun md5Hex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun rsaPkcs1v15Bytes(msg: String): ByteArray {
        val m = msg.toByteArray(Charsets.UTF_8)
        val psLen = 128 - 3 - m.size
        val em = ByteArray(128)
        em[0] = 0
        em[1] = 2
        for (i in 0 until psLen) {
            em[2 + i] = (1 + random.nextInt(255)).toByte()
        }
        em[2 + psLen] = 0
        System.arraycopy(m, 0, em, 3 + psLen, m.size)
        val c = BigInteger(1, em).modPow(PUB_EXP, MODULUS)
        val raw = c.toByteArray()
        return when {
            raw.size == 128 -> raw
            raw.size > 128 -> raw.copyOfRange(raw.size - 128, raw.size)
            else -> ByteArray(128 - raw.size) + raw
        }
    }

    private fun aesB64(text: String, key: String, iv: String = key): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(iv.toByteArray(Charsets.UTF_8))
        )
        return Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    private fun randomImei(): String {
        val digits = IntArray(14) { random.nextInt(10) }
        var sum = 0
        for (i in digits.indices) {
            val d = digits[i]
            sum += if (i % 2 == 1) {
                val t = d * 2
                if (t > 9) t - 9 else t
            } else d
        }
        val check = (10 - (sum % 10)) % 10
        return digits.joinToString("") + check
    }

    private fun randomBeacon(): String {
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-01").withZone(ZoneOffset.UTC).format(Instant.now())
        val r1 = 100000 + random.nextInt(900000)
        val r2 = 100000000 + random.nextInt(900000000)
        val timeKeys = setOf(1, 2, 13, 14, 17, 18, 21, 22, 25, 26, 29, 30, 33, 34, 37, 38)
        return buildString {
            for (i in 1..40) {
                when {
                    i in timeKeys -> append("k$i:$stamp$r1.$r2;")
                    i == 3 -> append("k3:0000000000000000;")
                    i == 4 -> append("k4:${randomStr(16, "123456789abcdef")};")
                    else -> append("k$i:${random.nextInt(10000)};")
                }
            }
        }
    }

    private fun payloadJson(): String {
        val androidId = randomStr(16, HEX_CHARS)
        val oz = aesB64(androidId, DEVICE_TOKEN_KEY, DEVICE_TOKEN_IV)
        val oo = aesB64("V2408A", DEVICE_TOKEN_KEY, DEVICE_TOKEN_IV)
        val uptimes = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneOffset.UTC)
            .format(Instant.now().minusSeconds(random.nextInt(14400).toLong()))

        val reserved = buildJsonObject {
            put("harmony", "0")
            put("clone", "0")
            put("containe", "")
            put("oz", oz)
            put("oo", oo)
            put("kelong", "0")
            put("ip", "192.168.1.2")
            put("uptimes", uptimes)
            put("multiUser", "0")
            put("bod", "sun")
            put("brd", "vivo")
            put("dv", "PD2408")
            put("firstLevel", "35")
            put("manufact", "vivo")
            put("name", "V2408A")
            put("host", "comdg01150014")
            put("kernel", "Linux localhost 6.6.89-android15-8-g1f71897ac249-abogki467805059-4k #1 SMP PREEMPT Thu Dec 11 01:56:00 UTC 2025 aarch64")
            put("pre", "0")
            put("av", APP_VERSION)
            put("ch", "")
        }.toString()

        return buildJsonObject {
            put("androidId", androidId)
            put("platformId", 1)
            put("appKey", APP_KEY)
            put("appVersion", APP_VERSION)
            put("beaconIdSrc", randomBeacon())
            put("brand", "vivo")
            put("channelId", "10003505")
            put("cid", "")
            put("imei", randomImei())
            put("imsi", "")
            put("mac", "")
            put("model", "V2408A")
            put("networkType", "wifi")
            put("oaid", "")
            put("osVersion", "Android 15,level 35")
            put("qimei", "")
            put("qimei36", "")
            put("sdkVersion", SDK_VERSION)
            put("targetSdkVersion", "30")
            put("audit", "")
            put("userId", "{}")
            put("packageId", "com.tencent.qqmusic")
            put("deviceType", "Phone")
            put("sdkName", "")
            put("reserved", reserved)
        }.toString()
    }

    fun registerQimei(http: EngineHttpClient): String {
        return runCatching {
            val cryptKey = randomStr(16, HEX_CHARS)
            val nonce = randomStr(16, HEX_CHARS)
            val ts = Instant.now().epochSecond
            val key = Base64.getEncoder().encodeToString(rsaPkcs1v15Bytes(cryptKey))
            val params = aesB64(payloadJson(), cryptKey)
            val extra = """{"appKey":"$APP_KEY"}"""
            val sign = md5Hex(key + params + (ts * 1000L).toString() + nonce + SECRET + extra)
            val hSign = md5Hex(PROXY_SIGN_SALT + ts.toString())

            val body = buildJsonObject {
                put("app", 0)
                put("os", 1)
                put("qimeiParams", buildJsonObject {
                    put("key", key)
                    put("params", params)
                    put("time", ts.toString())
                    put("nonce", nonce)
                    put("sign", sign)
                    put("extra", extra)
                })
            }.toString()

            val resp = http.postJson(
                url = PROXY_URL,
                jsonBody = body,
                headers = mapOf(
                    "Host" to "api.tencentmusic.com",
                    "method" to "GetQimei",
                    "service" to "trpc.tme_datasvr.qimeiproxy.QimeiProxy",
                    "appid" to PROXY_APPID,
                    "sign" to hSign,
                    "User-Agent" to "QQMusic",
                    "timestamp" to ts.toString()
                )
            )
            if (!resp.isOk) return ""
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val inner = root["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (inner.isBlank()) return ""
            val mid = json.parseToJsonElement(inner).jsonObject
            val innerData = mid["data"] as? JsonObject
            innerData?.get("q36")?.jsonPrimitive?.contentOrNull
                ?: mid["q36"]?.jsonPrimitive?.contentOrNull
                ?: ""
        }.getOrDefault("")
    }
}
