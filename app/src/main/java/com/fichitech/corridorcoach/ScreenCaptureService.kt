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
import android.view.View
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.WindowManager
import android.widget.TextView
import com.fichitech.corridorcoach.recognition.ScreenAnalyzer
import com.fichitech.corridorcoach.engine.GameState
import com.fichitech.corridorcoach.engine.GameEngine
import com.fichitech.corridorcoach.engine.WallOrientation
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

class ScreenCaptureService:Service() {
    private var projection:MediaProjection?=null
    private var reader:ImageReader?=null
    private var display:VirtualDisplay?=null
    private var overlay:TextView?=null
    private var adviceView:AdviceOverlayView?=null
    private var window:WindowManager?=null
    private var lastAnalysisAt=0L
    private var lastOcrAt=0L
    @Volatile private var ocrInFlight=false
    @Volatile private var lastMyWallsLeft:Int?=null
    @Volatile private var lastOpponentWallsLeft:Int?=null
    @Volatile private var lastObservation:ScreenAnalyzer.Result?=null
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val analysisExecutor=Executors.newSingleThreadExecutor()
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        lastMyWallsLeft=null; lastOpponentWallsLeft=null; lastObservation=null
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
            val now=android.os.SystemClock.elapsedRealtime()
            if(now-lastAnalysisAt<400L) { image.close(); return@setOnImageAvailableListener }
            lastAnalysisAt=now
            val observation=ScreenAnalyzer.analyze(image)
            lastObservation=observation
            updateOverlay(observation)
            if(now-lastOcrAt>=1200L && !ocrInFlight) {
                lastOcrAt=now
                ocrInFlight=true
                val frameWidth=image.width
                try {
                    textRecognizer.process(InputImage.fromMediaImage(image,0))
                        .addOnSuccessListener { recognized -> updateWallCounters(recognized,frameWidth,image.height) }
                        .addOnCompleteListener { ocrInFlight=false; image.close() }
                } catch (_:Exception) {
                    ocrInFlight=false
                    image.close()
                }
            } else image.close()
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
        val hint=AdviceOverlayView(this)
        adviceView=hint
        val hintParams=WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT,type,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
        try { window?.addView(hint,hintParams) } catch (_:Exception) {}
    }
    private fun updateWallCounters(recognized:Text, frameWidth:Int, frameHeight:Int) {
        var my:Int?=null
        var opponent:Int?=null
        val number=Regex("""(\d{1,2})\s*/\s*10""")
        for(block in recognized.textBlocks) for(line in block.lines) {
            val value=number.find(line.text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
            val box=line.boundingBox ?: continue
            if(box.centerY()>frameHeight*0.35f) continue
            if(box.centerX()<frameWidth/2) my=value else opponent=value
        }
        if(my!=null) lastMyWallsLeft=my
        if(opponent!=null) lastOpponentWallsLeft=opponent
        lastObservation?.let { updateOverlay(it) }
    }

    private fun updateOverlay(result:ScreenAnalyzer.Result) {
        analysisExecutor.execute {
        var hint:AdviceHint? = null
        val message = if (!result.found) {
            "Corridor Coach · поиск поля 9×9…\n${result.details}"
        } else if (result.isMyTurn == false) {
            "ХОД СОПЕРНИКА · жду изменения поля\n${result.details}"
        } else if (result.isMyTurn != true) {
            "Поле найдено · ${result.confidence}%\n${result.details}\nНе удалось определить активного игрока — жду уверенного сигнала, чтобы не дать подсказку не в свой ход."
        } else if (result.myMarkers.size != 1 || result.opponentMarkers.size != 1) {
            "Поле найдено · ${result.confidence}%\n${result.details}\nНеоднозначно определены фишки — подсказка пока не рассчитывается."
        } else {
            val state = GameState(
                me = result.myMarkers.single().cell,
                opponent = result.opponentMarkers.single().cell,
                walls = result.walls,
                myWallsLeft = lastMyWallsLeft ?: 10,
                opponentWallsLeft = lastOpponentWallsLeft ?: 10
            )
            val recommendation = GameEngine.recommend(state)
            hint = AdviceHint(result.boardLeft,result.boardTop,result.boardRight,result.boardBottom,recommendation.move,recommendation.wall,recommendation.myPath,recommendation.opponentPath)
            val action = recommendation.move?.let {
                "ХОД: ряд ${it.row + 1}, колонка ${it.col + 1}"
            } ?: recommendation.wall?.let {
                val orientation = if (it.orientation == WallOrientation.HORIZONTAL) "горизонтальная" else "вертикальная"
                "СТЕНА: ${orientation}, якорь ${it.row + 1},${it.col + 1} (если стены остались)"
            } ?: "Нет безопасного хода"
            "Поле распознано · ${result.confidence}%\n${result.details}\n" +
                (lastMyWallsLeft?.let { "Твои стены: ${it}/10\n" } ?: "Твои стены: счётчик пока не распознан (для расчёта принят максимум 10)\n") +
                "Твой путь: ${recommendation.myDistance} · соперник: ${recommendation.opponentDistance}\n" +
                action + "\n" + recommendation.reason
        }
        overlay?.post { overlay?.text = message }
        adviceView?.post { adviceView?.setHint(hint) }
        }
    }
    private fun createChannel(){if(Build.VERSION.SDK_INT>=26)getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("capture","Screen analysis",NotificationManager.IMPORTANCE_LOW))}
    override fun onDestroy(){display?.release();reader?.close();projection?.stop();textRecognizer.close();analysisExecutor.shutdownNow();overlay?.let{try{window?.removeView(it)}catch(_:Exception){}};adviceView?.let{try{window?.removeView(it)}catch(_:Exception){}};super.onDestroy()}
}

private data class AdviceHint(val left:Int,val top:Int,val right:Int,val bottom:Int,val move:com.fichitech.corridorcoach.engine.Cell?,val wall:com.fichitech.corridorcoach.engine.Wall?,val myPath:List<com.fichitech.corridorcoach.engine.Cell>,val opponentPath:List<com.fichitech.corridorcoach.engine.Cell>)

private class AdviceOverlayView(context:Context):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    @Volatile private var hint:AdviceHint?=null
    fun setHint(value:AdviceHint?){hint=value;invalidate()}
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val h=hint ?: return
        if(h.right<=h.left || h.bottom<=h.top) return
        val sx=width.toFloat()/resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val sy=height.toFloat()/resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val left=h.left*sx; val top=h.top*sy
        val cw=(h.right-h.left)*sx/9f; val ch=(h.bottom-h.top)*sy/8f
        fun drawRoute(path:List<com.fichitech.corridorcoach.engine.Cell>, color:Int) {
            if(path.isEmpty()) return
            paint.style=Paint.Style.STROKE
            paint.strokeWidth=5f
            paint.strokeCap=Paint.Cap.ROUND
            paint.color=color
            for(i in 1 until path.size) {
                val a=path[i-1]; val b=path[i]
                val ax=left+(a.col+0.5f)*cw; val ay=top+a.row*ch
                val bx=left+(b.col+0.5f)*cw; val by=top+b.row*ch
                canvas.drawLine(ax,ay,bx,by,paint)
            }
            paint.style=Paint.Style.FILL
            for(cell in path) {
                canvas.drawCircle(left+(cell.col+0.5f)*cw,top+cell.row*ch,5f,paint)
            }
        }
        drawRoute(h.myPath,Color.rgb(40,225,205))
        drawRoute(h.opponentPath,Color.rgb(255,145,35))
        val move=h.move
        if(move!=null) {
            val x=left+(move.col+0.5f)*cw
            val y=top+move.row*ch
            paint.style=Paint.Style.STROKE;paint.strokeWidth=6f;paint.color=Color.rgb(80,255,190)
            canvas.drawCircle(x,y,minOf(cw,ch)*0.34f,paint)
            paint.style=Paint.Style.FILL;paint.color=0x5530FFB0
            canvas.drawCircle(x,y,minOf(cw,ch)*0.27f,paint)
        } else {
            val wall=h.wall ?: return
            paint.style=Paint.Style.STROKE;paint.strokeWidth=10f;paint.strokeCap=Paint.Cap.ROUND;paint.color=Color.rgb(255,40,220)
            if(wall.orientation==com.fichitech.corridorcoach.engine.WallOrientation.HORIZONTAL) {
                val y=top+(wall.row+1)*ch
                canvas.drawLine(left+wall.col*cw,y,left+(wall.col+2)*cw,y,paint)
            } else {
                val x=left+(wall.col+1)*cw
                canvas.drawLine(x,top+wall.row*ch,x,top+(wall.row+2)*ch,paint)
            }
        }
    }
}