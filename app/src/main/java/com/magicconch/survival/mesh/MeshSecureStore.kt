package com.magicconch.survival.mesh

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 개인키·방 키·대화 기록을 Android Keystore의 AES 키로 암호화해 앱 전용 저장소에 둔다. */
class MeshSecureStore(context: Context) : MeshStorage {
    private val dir = File(context.noBackupFilesDir, "mesh").also { it.mkdirs() }
    private val logDir = File(dir, "rooms").also { it.mkdirs() }
    private val stateFile = File(dir, "state.bin")
    private val identityFile = File(dir, "identity.bin")
    private val relayFile = File(dir, "relay.bin")

    private val key: SecretKey by lazy { loadOrCreateKey() }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV_SIZE))
        cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE)
    }.getOrNull()

    private fun writeAtomic(file: File, data: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        // 전원이 끊겨도 빈 파일이 남지 않도록 이름을 바꾸기 전에 디스크에 내려쓴다.
        FileOutputStream(tmp).use {
            it.write(data)
            it.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            throw IOException("Cannot replace " + file.name)
        }
    }

    /** 파일이 없으면 null, 있는데 못 읽으면 예외. 일시적인 Keystore 오류로 신원과 연락처를 덮어쓰지 않기 위해서다. */
    private fun readSecure(file: File): ByteArray? {
        if (!file.exists()) return null
        return decrypt(file.readBytes()) ?: throw IOException("cannot read " + file.name)
    }

    fun loadOrCreateIdentity(): Identity {
        readSecure(identityFile)?.let { seed ->
            if (seed.size != MeshCrypto.KEY_SIZE) throw IOException("bad identity")
            return Identity(seed)
        }
        val created = Identity.generate()
        writeAtomic(identityFile, encrypt(created.seed))
        return created
    }

    /** 중계 보관함은 잃어도 되므로 못 읽으면 비운다. */
    fun loadRelay(): ByteArray? = runCatching { readSecure(relayFile) }.getOrNull()
    fun saveRelay(data: ByteArray) = writeAtomic(relayFile, encrypt(data))

    override fun loadState(): String? = readSecure(stateFile)?.toString(Charsets.UTF_8)
    override fun saveState(json: String) = writeAtomic(stateFile, encrypt(json.toByteArray(Charsets.UTF_8)))

    private val boardFile = android.util.AtomicFile(File(dir, "situation.bin"))

    fun loadBoard(): ByteArray? = try {
        boardFile.openRead().use { input ->
            require(input.channel.size() <= 600_000)
            decrypt(input.readBytes()) ?: throw IOException("Cannot decrypt situation board")
        }
    } catch (_: java.io.FileNotFoundException) { null }

    fun saveBoard(bytes: ByteArray) {
        val sealed = encrypt(bytes)
        val output = boardFile.startWrite()
        try {
            output.write(sealed)
            boardFile.finishWrite(output)
        } catch (e: Exception) {
            boardFile.failWrite(output)
            throw e
        }
    }

    private fun logFile(roomId: String): File {
        require(roomId.all { it in '0'..'9' || it in 'a'..'f' }) { "invalid room id" }
        return File(logDir, "$roomId.log")
    }

    private fun encodeLine(line: String) = Base64.getEncoder().encodeToString(encrypt(line.toByteArray(Charsets.UTF_8)))

    override fun readRoomLog(roomId: String): List<String> {
        val file = logFile(roomId)
        if (!file.exists()) return emptyList()
        return file.readLines().mapNotNull { encoded ->
            runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()?.let(::decrypt)?.toString(Charsets.UTF_8)
        }
    }

    override fun appendRoomLog(roomId: String, line: String) {
        logFile(roomId).appendText(encodeLine(line) + "\n")
    }

    override fun rewriteRoomLog(roomId: String, lines: List<String>) {
        writeAtomic(logFile(roomId), lines.joinToString("") { encodeLine(it) + "\n" }.toByteArray())
    }

    override fun deleteRoomLog(roomId: String) {
        logFile(roomId).delete()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "magic_conch_mesh_store"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
