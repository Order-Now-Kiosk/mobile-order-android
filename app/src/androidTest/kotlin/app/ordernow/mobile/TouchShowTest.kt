package app.ordernow.mobile

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ordernow.mobile.ui.TouchPicture
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 에뮬레이터에는 NFC 가 없어 ‘휴대폰을 대세요’ 화면이 나오지 않는다. 그 그림만 따로 그려 본다 */
@RunWith(AndroidJUnit4::class)
class TouchShowTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun 휴대폰이_키오스크로_다가가_닿았다가_돌아온다() {
        var at by mutableFloatStateOf(0f)
        rule.setContent { Box(Modifier.background(Color.White)) { TouchPicture { at } } }
        val shots = listOf(0f, 0.18f, 0.4f, 0.54f, 0.7f, 0.86f, 1f).map {
            at = it
            rule.waitForIdle()
            rule.onRoot().captureToImage().asAndroidBitmap().also { shot -> save(shot, "touch-${(it * 100).toInt()}.png") }
        }
        shots.dropLast(1).zipWithNext { a, b -> assertFalse("움직이지 않는다", a.sameAs(b)) }
        // 되풀이할 때 튀지 않는다
        assertTrue(shots.first().sameAs(shots.last()))
    }

    private fun save(shot: Bitmap, name: String) {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
        File(folder, name).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
