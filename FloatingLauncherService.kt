package com.minimal.floatlauncher

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.UserManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

class FloatingLauncherService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: View
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var launcherApps: LauncherApps
    private var allInstalledApps: List<AppModel> = emptyList()
    private var isDockedRight = true

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("InflateParams")
    override fun onCreate() {
        super.onCreate()
        try {
            startForegroundNotification()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            launcherApps = getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_launcher, null)

            val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            // Mulai tepat di tengah layar agar aman di semua resolusi (720p & 1080p)
            params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                x = 0
                y = 0
            }

            windowManager.addView(floatingView, params)
            loadAllProfileApps()
            setupUI()
            Toast.makeText(this, "MiniFloat Sidebar Aktif!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error Overlay: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadAllProfileApps() {
        val userManager = getSystemService(Context.USER_SERVICE) as UserManager
        val primaryUser = Process.myUserHandle()
        val profiles = userManager.userProfiles
        val loadedList = mutableListOf<AppModel>()

        for (profile in profiles) {
            val isDual = (profile != primaryUser)
            val activities = launcherApps.getActivityList(null, profile)

            for (activityInfo in activities) {
                val pkg = activityInfo.applicationInfo.packageName
                if (pkg == packageName) continue

                val label = activityInfo.label.toString()
                val icon = try {
                    activityInfo.getBadgedIcon(0)
                } catch (e: Exception) {
                    activityInfo.getIcon(0)
                }

                loadedList.add(
                    AppModel(
                        name = if (isDual) "$label (Ganda)" else label,
                        packageName = pkg,
                        componentName = activityInfo.componentName,
                        userHandle = profile,
                        icon = icon,
                        isDualApp = isDual
                    )
                )
            }
        }

        allInstalledApps = loadedList.sortedWith(
            compareBy({ it.name.lowercase() }, { it.isDualApp })
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupUI() {
        val edgeHandle = floatingView.findViewById<FrameLayout>(R.id.edgeHandleContainer)
        val expandedContainer = floatingView.findViewById<LinearLayout>(R.id.expandedContainer)
        val headerDragArea = floatingView.findViewById<RelativeLayout>(R.id.headerDragArea)
        val btnMinimize = floatingView.findViewById<TextView>(R.id.btnMinimize)
        val btnClose = floatingView.findViewById<TextView>(R.id.btnClose)
        val etSearch = floatingView.findViewById<EditText>(R.id.etSearchApp)
        val rvApps = floatingView.findViewById<RecyclerView>(R.id.rvApps)

        val adapter = AppAdapter(allInstalledApps) { app ->
            launchTargetApp(app)
            dockToEdge(expandedContainer, edgeHandle)
        }

        rvApps.layoutManager = GridLayoutManager(this, 4)
        rvApps.adapter = adapter

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString().trim().lowercase()
                val filtered = if (query.isEmpty()) {
                    allInstalledApps
                } else {
                    allInstalledApps.filter { it.name.lowercase().contains(query) }
                }
                adapter.updateList(filtered)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnClose.setOnClickListener { stopSelf() }
        btnMinimize.setOnClickListener { dockToEdge(expandedContainer, edgeHandle) }

        edgeHandle.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val screenWidth = resources.displayMetrics.widthPixels

                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        ensureTopStartGravity()
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY

                        val swipeThreshold = 40f
                        if (!isDragging && abs(dy) < 40f) {
                            if ((!isDockedRight && dx > swipeThreshold) || (isDockedRight && dx < -swipeThreshold)) {
                                expandPanel(edgeHandle, expandedContainer)
                                return true
                            }
                        }

                        if (abs(dx) > 15 || abs(dy) > 15) {
                            isDragging = true
                            params.x = initialX + dx.toInt()
                            params.y = initialY + dy.toInt()
                            windowManager.updateViewLayout(floatingView, params)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = abs(event.rawX - initialTouchX)
                        val dy = abs(event.rawY - initialTouchY)

                        if (dx < 15 && dy < 15) {
                            expandPanel(edgeHandle, expandedContainer)
                        } else if (isDragging) {
                            isDockedRight = event.rawX >= (screenWidth / 2f)
                            snapHandleToScreenEdge(edgeHandle)
                        }
                        return true
                    }
                }
                return false
            }
        })

        headerDragArea.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val screenWidth = resources.displayMetrics.widthPixels
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        ensureTopStartGravity()
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initialX + (event.rawX - initialTouchX).toInt()
                        params.y = initialY + (event.rawY - initialTouchY).toInt()
                        windowManager.updateViewLayout(floatingView, params)
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        isDockedRight = event.rawX >= (screenWidth / 2f)
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun ensureTopStartGravity() {
        if (params.gravity != (Gravity.TOP or Gravity.START)) {
            val location = IntArray(2)
            floatingView.getLocationOnScreen(location)
            params.gravity = Gravity.TOP or Gravity.START
            params.x = location[0]
            params.y = location[1]
        }
    }

    private fun dockToEdge(expanded: View, edgeHandle: View) {
        ensureTopStartGravity()
        expanded.visibility = View.GONE
        edgeHandle.visibility = View.VISIBLE
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        snapHandleToScreenEdge(edgeHandle)
    }

    private fun snapHandleToScreenEdge(edgeHandle: View) {
        val screenWidth = resources.displayMetrics.widthPixels
        edgeHandle.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val handleWidth = if (edgeHandle.measuredWidth > 0) edgeHandle.measuredWidth else 60

        params.x = if (isDockedRight) (screenWidth - handleWidth) else 0
        windowManager.updateViewLayout(floatingView, params)
    }

    private fun expandPanel(edgeHandle: View, expanded: View) {
        ensureTopStartGravity()
        val screenWidth = resources.displayMetrics.widthPixels
        edgeHandle.visibility = View.GONE
        expanded.visibility = View.VISIBLE

        expanded.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val panelWidth = if (expanded.measuredWidth > 0) expanded.measuredWidth else 650

        params.x = if (isDockedRight) (screenWidth - panelWidth - 20).coerceAtLeast(16) else 20
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        windowManager.updateViewLayout(floatingView, params)
    }

    private fun launchTargetApp(app: AppModel) {
        try {
            val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                ActivityOptions.makeBasic().apply {
                    launchBounds = Rect(80, 180, 680, 1100)
                }.toBundle()
            } else {
                null
            }
            launcherApps.startMainActivity(app.componentName, app.userHandle, null, options)
        } catch (e: Exception) {
            try {
                launcherApps.startMainActivity(app.componentName, app.userHandle, null, null)
            } catch (ex: Exception) {
                Toast.makeText(this, "Gagal membuka ${app.name}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startForegroundNotification() {
        val channelId = "minifloat_launcher_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "MiniFloat Sidebar",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("MiniFloat Sidebar Aktif")
            .setContentText("Swipe garis di pinggir layar untuk membuka aplikasi")
            .setSmallIcon(android.R.drawable.ic_dialog_dialer)
            .build()

        startForeground(101, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::floatingView.isInitialized) {
            windowManager.removeView(floatingView)
        }
    }
}
