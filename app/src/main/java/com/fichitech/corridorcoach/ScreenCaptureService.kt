package com.fichitech.corridorcoach

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.fichitech.corridorcoach.recognition.ScreenAnalyzer

class ScreenCaptureService:Service() {
    private var projection:MediaProjection?=null
    private var reader:ImageReader?=null
    private var display:VirtualDisplay?=null
    private var overlay:TextView?=null
    private var window:WindowManager?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        createChannel()
        val notification=Notification.Builder(this,"capture").setContentTitle("Corridor Coach").setContentText("Анализ игрового поля активен").setSmallIcon(android.R.drawable.ic_menu_search).build()
        if(Build.VERSION.SDK_INT>=29) startForeground(9,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(9,notification)
        val code=intent?.getIntExtra("resultCode",Activity.RESULT_CANCELED)?:return START_NOT_STICKY
        val data=intent.getParcelableExtra<Intent>("data")?:return START_NOT_STICKY
        val mgr=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection=mgr.getMediaProjection(code,data)
        projection?.registerCallback(object:MediaProjection.Callback(){ override fun onStop(){ stopSelf() } },android.os.Handler(mainLooper))
        val dm=resources.displayMetrics
        reader=ImageReader.newInstance(dm.widthPixels,dm.heightPixels,PixelFormat.RGBA_8888,2)
        display=projection?.createVirtualDisplay("CorridorCoachCapture",dm.widthPixels,dm.heightPixels,dm.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader?.surface,null,null)
        reader?.setOnImageAvailableListener({ source ->
            val image=source.acquireLatestImage() ?: return@setOnImageAvailableListener
            try { updateOverlay(ScreenAnalyzer.analyze(image)) } finally { image.close() }
        },null)
        showOverlay("Corridor Coach\nИщу игровое поле…")
        return START_NOT_STICKY
    }
    private fun showOverlay(text:String) {
        if(!android.provider.Settings.canDrawOverlays(this)) return
        window=getSystemService(WINDOW_SERVICE) as WindowManager
        val v=TextView(this).apply { this.text=text; setTextColor(Color.WHITE); setBackgroundColor(0xDD17212B.toInt()); textSize=13f; setPadding(18,12,18,12) }
        overlay=v
        val type=if(Build.VERSION.SDK_INT>=26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params=WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,type,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT).apply { gravity=Gravity.TOP or Gravity.END; x=12; y=120 }
        try { window?.addView(v,params) } catch (_:Exception) {}
    }
    private fun updateOverlay(result:ScreenAnalyzer.Result) {
        val message=if(result.found) "Поле 9×9 обнаружено\nУверенность: ${result.confidence}%\n${result.details}\nРаспознавание фишек и стен в разработке" else "Ищу поле 9×9…\n${result.details}"
        overlay?.post { overlay?.text=message }
    }
    private fun createChannel(){if(Build.VERSION.SDK_INT>=26)getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("capture","Screen analysis",NotificationManager.IMPORTANCE_LOW))}
    override fun onDestroy(){display?.release();reader?.close();projection?.stop();overlay?.let{try{window?.removeView(it)}catch(_:Exception){}};super.onDestroy()}
}