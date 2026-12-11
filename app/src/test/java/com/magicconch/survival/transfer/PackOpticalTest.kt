package com.magicconch.survival.transfer

import com.magicconch.survival.mesh.Identity
import org.junit.Assert.*
import org.junit.Test

class PackOpticalTest {
    private val signer = Identity.generate()
    private fun sender(n: Int): PackOptical.Sender {
        val bytes = ByteArray(n).also { java.util.Random(5).nextBytes(it) }
        val manifest = PackIndex("의료카드.gpx", n.toLong(), listOf(PackIndex.digest(bytes)))
        return PackOptical.Sender(bytes, manifest, PackAttestation.sign(signer, manifest.id))
    }
    @Test fun reversedDuplicateAndLostFramesAtEveryGroupIncludingTail() {
        for (size in listOf(1, 512, 513, 6 * 512, 6 * 512 + 17, PackOptical.LIMIT)) {
            val send = sender(size)
            val receive = PackOptical.Receiver()
            for (i in (0 until send.count).reversed()) {
                if (i % 7 == 0) continue
                assertTrue(receive.add(send.frame(i)))
                assertTrue(receive.add(send.frame(i)))
            }
            assertArrayEquals(send.bytes, receive.verifiedFile())
        }
    }
    @Test fun corruptedDataFailsFullDigestAndCanBeReplaced() {
        val send = sender(512)
        val frame = send.frame(0)
        val fields = frame.split('/')
        val mutated = fields.take(4).joinToString("/") + "/" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(512))
        val receiver = PackOptical.Receiver()
        assertTrue(receiver.add(mutated))
        assertNull(receiver.verifiedFile())
        assertFalse(receiver.add(sender(4).frame(0)))
        assertFalse(receiver.add(frame.replace(fields[2], "0".repeat(192))))
        assertTrue(receiver.add(frame))
        assertArrayEquals(send.bytes, receiver.verifiedFile())
    }
}
