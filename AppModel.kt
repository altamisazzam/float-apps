package com.minimal.floatlauncher

import android.content.ComponentName
import android.graphics.drawable.Drawable
import android.os.UserHandle

data class AppModel(
    val name: String,
    val packageName: String,
    val componentName: ComponentName,
    val userHandle: UserHandle,
    val icon: Drawable,
    val isDualApp: Boolean
)
