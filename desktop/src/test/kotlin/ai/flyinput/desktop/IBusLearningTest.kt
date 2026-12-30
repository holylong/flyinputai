package ai.flyinput.desktop

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class IBusLearningTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun persistOnlyConfirmedChineseAggregatesAndHonorDisableAndClearAcrossRestarts() {
        val file = temp.root.toPath().resolve("flyinput/learning.bin")
        val selected = IBusLearning(file).use { model ->
            assertTrue(model.enabled)
            for (text in listOf("shipin", "744746", "!", "视频。", "")) {
                model.record(text)
                assertNull(model.usage(text))
            }
            assertFalse(Files.exists(file))
            model.record("视频")
            model.record("视频")
            val row = model.usage("视频")!!
            assertEquals(2, row.count)
            assertTrue(row.lastUsed > 0)
            model.recent!!.record("shipin", "视频", "", null)
            assertEquals("视频", model.recent!!.last("shipin", System.currentTimeMillis()))
            model.enable(false)
            assertNull(model.recent)
            assertNull(model.usage("视频"))
            model.record("食品")
            row
        }
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        val stored = Files.readAllBytes(file).toString(Charsets.UTF_8)
        assertFalse("视频" in stored)
        assertFalse("shipin" in stored)
        IBusLearning(file).use { model ->
            assertFalse(model.enabled)
            assertNull(model.usage("视频"))
            model.enable(true)
            assertNull(model.usage("食品"))
            assertEquals(selected, model.usage("视频"))
            model.clear()
            assertNull(model.usage("视频"))
        }
        IBusLearning(file).use { model ->
            assertTrue(model.enabled)
            assertNull(model.usage("视频"))
        }
    }

    @Test fun corruptOrUnwritableProfileDoesNotBreakTyping() {
        val invalid = temp.newFile().toPath()
        Files.writeString(invalid, "truncated")
        IBusLearning(invalid).use { model ->
            assertFalse(model.enabled)
            assertNull(model.usage("视频"))
        }
        IBusLearning(invalid.resolve("learning.bin")).use { model ->
            model.record("视频")
            assertEquals(1, model.usage("视频")?.count)
        }
    }
}
