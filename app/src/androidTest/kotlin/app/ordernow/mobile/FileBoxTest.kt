package app.ordernow.mobile

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ordernow.core.order.Saved
import app.ordernow.mobile.store.FileBox
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FileBoxTest {
    private val folder = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "box").apply { deleteRecursively() }

    @Test
    fun 적으면_그대로_읽히고_못_적으면_알린다() {
        val box = FileBox(File(folder, "saved.json"))
        assertTrue(box.save(Saved(textSize = 2)))
        assertEquals(2, box.load()?.textSize)
        // 폴더가 있어야 할 자리에 파일이 있어 쓸 수 없다
        assertFalse(FileBox(File(folder, "saved.json/saved.json")).save(Saved()))
    }
}
