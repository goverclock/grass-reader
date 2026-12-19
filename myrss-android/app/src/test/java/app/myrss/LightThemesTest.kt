package app.myrss

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class LightThemesTest {
    private fun luminance(hex:String):Double {
        val rgb=hex.removePrefix("#").toInt(16)
        val channels=listOf(rgb shr 16 and 255,rgb shr 8 and 255,rgb and 255).map {
            val x=it/255.0;if(x<=.04045) x/12.92 else ((x+.055)/1.055).pow(2.4)
        }
        return channels[0]*.2126+channels[1]*.7152+channels[2]*.0722
    }
    private fun contrast(a:String,b:String):Double {
        val x=luminance(a);val y=luminance(b)
        return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
    }
    @Test fun allLightPalettesHaveReadableTextAndButtons() {
        assertEquals(5,lightThemes.map { it.key }.toSet().size)
        lightThemes.forEach {
            assertTrue(it.title,contrast(it.text,it.background)>=4.5)
            assertTrue(it.title,contrast(it.muted,it.surface)>=4.5)
            assertTrue(it.title,contrast("#FFFFFF",it.primary)>=4.5)
        }
    }
    @Test fun readerBodyUsesTheSelectedPalette() {
        val article=Article("theme-test",JSONObject().put("title","Article"),false,false,false,0f)
        lightThemes.forEach {
            val html=readerHtml(article,false,18f,it.key).first
            assertTrue(html.contains("background:${it.background}"))
            assertTrue(html.contains("color:${it.text}"))
            assertTrue(html.contains("a{color:${it.primary}"))
        }
    }
    @Test fun unknownPaletteFallsBackToTheExistingWarmTheme() {
        assertEquals("warm",lightTheme("missing").key)
        assertEquals(WarmLightBackground,lightTheme("warm").background)
    }
}
