package app.myrss

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

fun openOriginalApp(context: Context, link: OriginalAppLink): Boolean = launchOriginalApp(link) { attempt ->
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(attempt.uri))
        .setPackage(attempt.packageName)
        .addCategory(Intent.CATEGORY_BROWSABLE)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        // startActivity does not require package enumeration/QUERY_ALL_PACKAGES on Android 11+.
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
