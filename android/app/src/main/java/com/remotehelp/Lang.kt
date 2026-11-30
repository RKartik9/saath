package com.remotehelp

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate

/** Services don't get AppCompat's in-app language on Android < 13, so apply it here for their text. */
fun Context.localized(): Context {
    val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
    if (tags.isEmpty()) return this
    val c = Configuration(resources.configuration).apply { setLocales(LocaleList.forLanguageTags(tags)) }
    return createConfigurationContext(c)
}
