package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.*
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import java.io.File
import org.junit.*

class RailCenterTest {
 @get:Rule val rule = createComposeRule()
 @Test fun centeredAndSelectable() {
    Assume.assumeTrue(Build.HARDWARE in setOf("ranchu","goldfish"))
    val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    val selected=mutableIntStateOf(1)
    val lang=mutableStateOf(Language.ZH)
    val width=mutableIntStateOf(212)
    val scale=mutableFloatStateOf(1f)
    val glass=mutableStateOf(true)
    val names=mutableStateOf<List<String>>(emptyList())
    rule.setContent {
        val l=remember(lang.value){ UiLanguage(lang.value,lang.value,ctx.resources){} }
        SideEffect { names.value=waveDestinations.map { l.label(it.title) } }
        CompositionLocalProvider(LocalLanguage provides l, LocalDensity provides Density(2.5f,scale.floatValue),
            LocalNightMotion provides NightMotion(false), LocalFlowGlass provides true) {
            MaterialTheme(colorScheme=previewColors(Appearance(),Color(0xffa18cff))) {
                Box(Modifier.testTag("frame").width(width.intValue.dp).background(
                    Brush.verticalGradient(listOf(Color(0xff3f3b70),Color(0xff272243)))).padding(vertical=8.dp)) {
                    RailTabs(selected.intValue,selected.intValue.toFloat(),{selected.intValue=it},true,glass.value,
                        if(glass.value) 1f else 0f,false,remember { mutableStateOf<Float?>(null) },
                        remember { mutableFloatStateOf(0f) })
                }
            }
        }
    }
    fun verify(tag:String) {
        rule.waitForIdle()
        val frame=rule.onNodeWithTag("frame")
        val outer=frame.fetchSemanticsNode().boundsInRoot
        val rects=names.value.map { rule.onNodeWithText(it,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot }
        val offset=rects.first().center.x - 42.5f - outer.center.x
        android.util.Log.i("RailCenterTest","$tag dx=$offset left=${rects.map{it.left}} width=${outer.width}")
        Assert.assertTrue(kotlin.math.abs(offset)<2)
        Assert.assertTrue(rects.all{ it.left==rects.first().left && it.right<=outer.right })
        val bmp=frame.captureToImage().asAndroidBitmap()
        File(ctx.cacheDir,"rail-$tag.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    verify("zh")
    for(i in listOf(0,2,1)){
        rule.onNodeWithText(names.value[i]).performClick()
        rule.runOnIdle { Assert.assertEquals(i,selected.intValue) }
    }
    rule.onNodeWithTag("frame").performTouchInput { swipeUp() }
    rule.waitForIdle()
    rule.runOnIdle { lang.value=Language.EN; width.intValue=152; scale.floatValue=1.25f }
    verify("en")
    rule.runOnIdle { width.intValue=172; lang.value=Language.ZH; glass.value=false }
    verify("fixed")
 }
}
