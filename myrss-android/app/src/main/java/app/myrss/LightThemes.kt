package app.myrss

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

data class LightTheme(val key:String,val title:String,val background:String,val surface:String,val primary:String,
    val container:String,val text:String,val muted:String,val outline:String)
val lightThemes=listOf(
    LightTheme("warm","暖米","#FFF8F1","#FFF2E7","#8B4A2B","#FFDBCC","#2F241E","#5B493E","#DCCABD"),
    LightTheme("grass","浅草","#F5F9F2","#EBF3E5","#3F6745","#D7E9D2","#223025","#506350","#CFDCCD"),
    LightTheme("sky","晴空","#F5F9FF","#EDF4FD","#355E8A","#D9E8FB","#233144","#52637A","#CCD9EA"),
    LightTheme("rose","樱粉","#FFF7F8","#FFF0F3","#8A4C63","#F8DCE6","#392A31","#735961","#E8CFD7"),
    LightTheme("white","素白","#FAFAFA","#FFFFFF","#3F5B55","#E0EBE7","#242B29","#5E6864","#D9DFDC")
)
fun lightTheme(key:String)=lightThemes.firstOrNull { it.key==key } ?: lightThemes.first()
fun themeColor(value:String)=Color(0xFF000000L or value.removePrefix("#").toLong(16))
fun grassColorScheme(dark:Boolean,key:String)=if(dark||lightTheme(key).key=="warm") warmColorScheme(dark) else {
    val t=lightTheme(key)
    lightColorScheme(
        primary=themeColor(t.primary),onPrimary=Color.White,
        primaryContainer=themeColor(t.container),onPrimaryContainer=themeColor(t.text),
        secondary=themeColor(t.muted),onSecondary=Color.White,
        secondaryContainer=themeColor(t.container),onSecondaryContainer=themeColor(t.text),
        tertiary=themeColor(t.primary),onTertiary=Color.White,
        tertiaryContainer=themeColor(t.container),onTertiaryContainer=themeColor(t.text),
        background=themeColor(t.background),onBackground=themeColor(t.text),
        surface=themeColor(t.background),onSurface=themeColor(t.text),
        surfaceVariant=themeColor(t.container),onSurfaceVariant=themeColor(t.muted),
        surfaceContainerLowest=Color.White,surfaceContainerLow=themeColor(t.surface),
        surfaceContainer=themeColor(t.surface),surfaceContainerHigh=themeColor(t.container),surfaceContainerHighest=themeColor(t.container),
        outline=themeColor(t.muted),outlineVariant=themeColor(t.outline),
        inverseSurface=themeColor(t.text),inverseOnSurface=themeColor(t.background),inversePrimary=themeColor(t.container)
    )
}
