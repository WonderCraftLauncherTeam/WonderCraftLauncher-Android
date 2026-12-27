package com.WCL.launcher.core.session

import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import okio.use

/**
 * 离线玩家 UUID：与 JVM `UUID.nameUUIDFromBytes(("OfflinePlayer:"+name).UTF_8)` 一致（MD5 / version 3）。
 * 使用 okio MD5，可在 common 中使用。自主实现，未复制启动器源码。
 */
object OfflineUuid {
    fun fromUsername(username: String): String {
        val input = "OfflinePlayer:$username".encodeToByteArray()
        val hashing = HashingSink.md5(blackholeSink())
        hashing.buffer().use { it.write(input) }
        val digest = hashing.hash.toByteArray()
        // version 3
        digest[6] = ((digest[6].toInt() and 0x0f) or 0x30).toByte()
        // IETF variant
        digest[8] = ((digest[8].toInt() and 0x3f) or 0x80).toByte()
        return formatUuid(digest)
    }

    private fun formatUuid(bytes: ByteArray): String {
        require(bytes.size >= 16)
        fun b(i: Int) = (bytes[i].toInt() and 0xff).toString(16).padStart(2, '0')
        return buildString(36) {
            append(b(0)); append(b(1)); append(b(2)); append(b(3)); append('-')
            append(b(4)); append(b(5)); append('-')
            append(b(6)); append(b(7)); append('-')
            append(b(8)); append(b(9)); append('-')
            append(b(10)); append(b(11)); append(b(12)); append(b(13)); append(b(14)); append(b(15))
        }
    }
}
