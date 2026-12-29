package com.lenomusic.engine.crypto

import java.math.BigInteger
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Port of LenoMusic's netease_crypto.leno (weapi: double AES-128-CBC + 1024-bit RSA).
 */
object NeteaseCrypto {
    private const val IV = "0102030405060708"
    private const val KEY_ONE = "0CoJUm6Qyw8W8jud"
    const val SECRET_KEY = "xYz9Kq2LmN8pR4sT"
    private val PUB_EXP = BigInteger.valueOf(65537L)
    private val MODULUS = BigInteger(
        "e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b72515" +
            "2b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ec" +
            "bda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d8" +
            "13cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7",
        16
    )

    fun aesOnce(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val keySpec = SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES")
        val ivSpec = IvParameterSpec(IV.toByteArray(Charsets.UTF_8))
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, ivSpec)
        val encrypted = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    fun weapiParams(json: String, secondKey: String = SECRET_KEY): String =
        aesOnce(aesOnce(json, KEY_ONE), secondKey)

    fun rsaEncrypt(key: String = SECRET_KEY): String {
        val reversedBytes = key.reversed().toByteArray(Charsets.UTF_8)
        val m = BigInteger(1, reversedBytes)
        val c = m.modPow(PUB_EXP, MODULUS)
        return c.toString(16).padStart(256, '0')
    }

    private fun urlSafeFormBase64(b64: String): String = buildString(b64.length + 16) {
        for (ch in b64) {
            when (ch) {
                '+' -> append("%2B")
                '/' -> append("%2F")
                '=' -> append("%3D")
                else -> append(ch)
            }
        }
    }

    fun weapiBody(json: String, secondKey: String = SECRET_KEY): String {
        val params = urlSafeFormBase64(weapiParams(json, secondKey))
        val encSecKey = rsaEncrypt(secondKey)
        return "params=$params&encSecKey=$encSecKey"
    }
}
