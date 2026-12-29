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
    private val wallOwnershipLock=Any()
    private var lastTrackedResult:ScreenAnalyzer.Result?=null
    private var previousTurn:Boolean?=null
    // Quoridor walls are permanent during a game. Keep a temporal board model:
    // a one-frame recognition miss must not erase a wall or change its owner.
    private val pendingWallHits=mutableMapOf<com.fichitech.corridorcoach.engine.Wall,Int>()
    private val knownWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val myPlacedWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val opponentPlacedWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val unattributedWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val analysisExecutor=Executors.newSingleThreadExecutor()
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        lastMyWallsLeft=null; lastOpponentWallsLeft=null; lastObservation=null
        synchronized(wallOwnershipLock) {
            lastTrackedResult=null; previousTurn=null; pendingWallHits.clear(); knownWalls.clear()
            myPlacedWalls.clear(); opponentPlacedWalls.clear(); unattributedWalls.clear()
        }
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
        val v=TextView(this).apply { this.text=text; setTextColor(Color.WHITE); setBackgroundColor(0xDD17212B.toInt()); textSize=11f; maxLines=4; ellipsize=android.text.TextUtils.TruncateAt.END; maxWidth=(resources.displayMetrics.density*240f).toInt(); setPadding(12,8,12,8) }
        overlay=v
        val type=if(Build.VERSION.SDK_INT>=26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params=WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,type,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT).apply { gravity=Gravity.TOP or Gravity.END; x=8; y=8 }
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

    private data class WallOwnershipSnapshot(
        val all:Set<com.fichitech.corridorcoach.engine.Wall>,
        val mine:Set<com.fichitech.corridorcoach.engine.Wall>,
        val opponent:Set<com.fichitech.corridorcoach.engine.Wall>,
        val unknown:Set<com.fichitech.corridorcoach.engine.Wall>
    )

    // Walls never disappear in Quoridor. Confirm a new detection in two distinct
    // captured frames, then keep it for the whole session. Attribute it only when
    // a reliable turn transition brackets its appearance; otherwise keep neutral.
    private fun trackWallOwnership(result:ScreenAnalyzer.Result):WallOwnershipSnapshot =
        synchronized(wallOwnershipLock) {
            if(lastTrackedResult === result) {
                return@synchronized WallOwnershipSnapshot(
                    knownWalls.toSet(), myPlacedWalls.toSet(),
                    opponentPlacedWalls.toSet(), unattributedWalls.toSet()
                )
            }
            val oldTurn=previousTurn
            val newlyConfirmed=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
            for(wall in result.walls) {
                if(wall in knownWalls) continue
                val hits=(pendingWallHits[wall] ?: 0)+1
                pendingWallHits[wall]=hits
                if(hits>=2) newlyConfirmed.add(wall)
            }
            for(wall in newlyConfirmed) {
                knownWalls.add(wall)
                pendingWallHits.remove(wall)
            }
            if(newlyConfirmed.isNotEmpty()) {
                when {
                    oldTurn==true && result.isMyTurn==false -> myPlacedWalls.addAll(newlyConfirmed)
                    oldTurn==false && result.isMyTurn==true -> opponentPlacedWalls.addAll(newlyConfirmed)
                    else -> unattributedWalls.addAll(newlyConfirmed)
                }
            }
            if(result.isMyTurn!=null) previousTurn=result.isMyTurn
            lastTrackedResult=result
            WallOwnershipSnapshot(knownWalls.toSet(),myPlacedWalls.toSet(),
                opponentPlacedWalls.toSet(),unattributedWalls.toSet())
        }

    private fun updateOverlay(result:ScreenAnalyzer.Result) {
        analysisExecutor.execute {
        var hint:AdviceHint? = null
        val ownership = if (result.found) trackWallOwnership(result) else WallOwnershipSnapshot(emptySet(),emptySet(),emptySet(),emptySet())
        val boardDetails = if (result.found)
            "Сетка 9×9; стен в модели: ${ownership.all.size} (распознано в кадре: ${result.walls.size}); фишки: ${result.myMarkers.size}/${result.opponentMarkers.size}"
            else result.details
        // Routes are a persistent visual aid and do not depend on whose turn it is.
        // Calculate them whenever both pawns are unambiguous; recommendations remain turn-gated.
        if (result.found && result.myMarkers.size == 1 && result.opponentMarkers.size == 1) {
            val routeState = GameState(
                me = result.myMarkers.single().cell,
                opponent = result.opponentMarkers.single().cell,
                walls = ownership.all,
                myWallsLeft = lastMyWallsLeft ?: 10,
                opponentWallsLeft = lastOpponentWallsLeft ?: 10
            )
            val persistentMyRoute = GameEngine.shortestPath(routeState, routeState.me, routeState.myGoalRow, routeState.opponent)
            val persistentOpponentRoute = GameEngine.shortestPath(routeState, routeState.opponent, routeState.opponentGoalRow, routeState.me)
            hint = AdviceHint(result.boardLeft,result.boardTop,result.boardRight,result.boardBottom,null,null,ownership.mine,ownership.opponent,ownership.unknown,result.myMarkers.single().cell,result.opponentMarkers.single().cell,persistentMyRoute,persistentOpponentRoute)
        } else if (result.found) {
            hint = AdviceHint(result.boardLeft,result.boardTop,result.boardRight,result.boardBottom,null,null,ownership.mine,ownership.opponent,ownership.unknown,result.myMarkers.singleOrNull()?.cell,result.opponentMarkers.singleOrNull()?.cell,emptyList(),emptyList())
        }
        val message = if (!result.found) {
            "Corridor Coach · поиск поля 9×9…\n${boardDetails}"
        } else if (result.isMyTurn != true) {
            val turnText = if (result.isMyTurn == false) "ХОД СОПЕРНИКА · жду изменения поля"
                else "ХОД НЕ РАСПОЗНАН · подсказка отключена до определения активного игрока"
            "${turnText}\n${boardDetails}"
        } else if (result.myMarkers.size != 1 || result.opponentMarkers.size != 1) {
            "Поле найдено · ${result.confidence}%\n${boardDetails}\nНеоднозначно определены фишки — подсказка пока не рассчитывается."
        } else {
            val state = GameState(
                me = result.myMarkers.single().cell,
                opponent = result.opponentMarkers.single().cell,
                walls = ownership.all,
                // Do not simulate wall replies with guessed inventories.
                myWallsLeft = lastMyWallsLeft ?: 10,
                opponentWallsLeft = lastOpponentWallsLeft ?: 10
            )
            val recommendation = GameEngine.recommend(state)
            val route = GameEngine.shortestPath(state, state.me, state.myGoalRow, state.opponent)
            val opponentRoute = GameEngine.shortestPath(state, state.opponent, state.opponentGoalRow, state.me)
            hint = AdviceHint(result.boardLeft,result.boardTop,result.boardRight,result.boardBottom,recommendation.move,recommendation.wall,ownership.mine,ownership.opponent,ownership.unknown,result.myMarkers.single().cell,result.opponentMarkers.single().cell,route,opponentRoute)
            val action = recommendation.move?.let {
                "ХОД: ряд ${it.row + 1}, колонка ${it.col + 1}"
            } ?: recommendation.wall?.let {
                val orientation = if (it.orientation == WallOrientation.HORIZONTAL) "горизонтальная" else "вертикальная"
                "СТЕНА: ${orientation}, якорь ${it.row + 1},${it.col + 1} (если стены остались)"
            } ?: "Нет безопасного хода"
            "Поле распознано · ${result.confidence}%\n${boardDetails}\n" +
                (lastMyWallsLeft?.let { "Твои стены: ${it}/10\n" } ?: "Твои стены: счётчик не распознан, расчёт с запасом 10\n") +
                (lastOpponentWallsLeft?.let { "Стены соперника: ${it}/10\n" } ?: "Стены соперника: счётчик не распознан, расчёт с запасом 10\n") +
                "Твой путь: ${recommendation.myDistance} · соперник: ${recommendation.opponentDistance}\n" +
                action + "\n" + recommendation.reason
        }
        overlay?.post { overlay?.text = message.lines().take(4).joinToString("\n") }
        adviceView?.post { adviceView?.setHint(hint) }
        }
    }
    private fun createChannel(){if(Build.VERSION.SDK_INT>=26)getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("capture","Screen analysis",NotificationManager.IMPORTANCE_LOW))}
    override fun onDestroy(){display?.release();reader?.close();projection?.stop();textRecognizer.close();analysisExecutor.shutdownNow();overlay?.let{try{window?.removeView(it)}catch(_:Exception){}};adviceView?.let{try{window?.removeView(it)}catch(_:Exception){}};super.onDestroy()}
}

private data class AdviceHint(val left:Int,val top:Int,val right:Int,val bottom:Int,val move:com.fichitech.corridorcoach.engine.Cell?,val wall:com.fichitech.corridorcoach.engine.Wall?,val walls:Set<com.fichitech.corridorcoach.engine.Wall>,val opponentWalls:Set<com.fichitech.corridorcoach.engine.Wall>,val unknownWalls:Set<com.fichitech.corridorcoach.engine.Wall>,val myPawn:com.fichitech.corridorcoach.engine.Cell?,val opponentPawn:com.fichitech.corridorcoach.engine.Cell?,val path:List<com.fichitech.corridorcoach.engine.Cell>,val opponentPath:List<com.fichitech.corridorcoach.engine.Cell>)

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
        val cw=(h.right-h.left)*sx/9f; // top/bottom are the centers of the first/last rows: eight intervals.
        val ch=(h.bottom-h.top)*sy/8f
        fun drawWall(wall:com.fichitech.corridorcoach.engine.Wall,color:Int,stroke:Float) {
            paint.style=Paint.Style.STROKE;paint.strokeWidth=stroke;paint.strokeCap=Paint.Cap.ROUND;paint.color=color
            if(wall.orientation==com.fichitech.corridorcoach.engine.WallOrientation.HORIZONTAL) {
                val y=top+(wall.row+0.5f)*ch
                canvas.drawLine(left+wall.col*cw,y,left+(wall.col+2f)*cw,y,paint)
            } else {
                val x=left+(wall.col+1f)*cw
                canvas.drawLine(x,top+(wall.row-0.5f)*ch,x,top+(wall.row+1.5f)*ch,paint)
            }
        }
        // Only walls attributed from a confirmed turn transition get player
        // colors. Startup/ambiguous walls stay neutral instead of being falsely
        // painted as ours.
        h.walls.forEach { drawWall(it,Color.rgb(40,245,95),11f) }
        h.opponentWalls.forEach { drawWall(it,Color.rgb(235,55,65),10f) }
        h.unknownWalls.forEach { drawWall(it,Color.rgb(205,210,220),8f) }
        // Draw both shortest routes from the same board snapshot. Green is our
        // route to the top; orange is the opponent route to the bottom.
        // Draw the complete playable-area contour, including the half-cell margins
        // around the first and last pawn rows. The route endpoints remain on goal centers.
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=2f
        paint.color=Color.argb(105, 220, 230, 238)
        canvas.drawRect(left, top-ch*0.5f, left+9f*cw, top+8.5f*ch, paint)

        fun drawRoute(path:List<com.fichitech.corridorcoach.engine.Cell>,color:Int,stroke:Float) {
            if(path.size<2) return
            paint.style=Paint.Style.STROKE;paint.strokeWidth=stroke;paint.strokeCap=Paint.Cap.ROUND
            paint.color=Color.argb(105, Color.red(color), Color.green(color), Color.blue(color))
            for(i in 0 until path.lastIndex) {
                val a=path[i];val b=path[i+1]
                // Each segment joins adjacent legal cells; no diagonal shortcut.
                canvas.drawLine(left+(a.col+0.5f)*cw,top+a.row*ch,
                    left+(b.col+0.5f)*cw,top+b.row*ch,paint)
            }
            paint.style=Paint.Style.FILL
            paint.color=Color.argb(115, Color.red(color), Color.green(color), Color.blue(color))
            val radius=minOf(cw,ch)*0.075f
            path.forEach { cell ->
                canvas.drawCircle(left+(cell.col+0.5f)*cw,top+cell.row*ch,radius,paint)
            }
        }
        drawRoute(h.opponentPath,Color.rgb(255,155,45),4f)
        drawRoute(h.path,Color.rgb(55,190,75),6f)

        // High-contrast pawn markers make recognition and player assignment
        // explicit even when one of the route calculations has no solution.
        fun drawPawnMarker(cell:com.fichitech.corridorcoach.engine.Cell?, fillColor:Int) {
            if(cell==null || cell.row !in 0..8 || cell.col !in 0..8) return
            val x=left+(cell.col+0.5f)*cw
            val y=top+cell.row*ch
            val radius=minOf(cw,ch)*0.19f
            paint.style=Paint.Style.FILL
            paint.color=Color.argb(220, 15, 20, 28)
            canvas.drawCircle(x,y,radius*1.35f,paint)
            paint.color=fillColor
            canvas.drawCircle(x,y,radius,paint)
            paint.style=Paint.Style.STROKE
            paint.strokeWidth=maxOf(2f, minOf(cw,ch)*0.035f)
            paint.color=Color.WHITE
            canvas.drawCircle(x,y,radius,paint)
            paint.style=Paint.Style.FILL
            paint.color=Color.WHITE
            canvas.drawCircle(x,y,radius*0.22f,paint)
        }
        drawPawnMarker(h.myPawn,Color.WHITE)
        drawPawnMarker(h.opponentPawn,Color.rgb(255,80,170))
        val move=h.move
        if(move!=null) {
            val x=left+(move.col+0.5f)*cw
            val y=top+move.row*ch
            paint.style=Paint.Style.STROKE;paint.strokeWidth=7f;paint.color=Color.rgb(0,0,255)
            canvas.drawCircle(x,y,minOf(cw,ch)*0.34f,paint)
        }
        h.wall?.let { drawWall(it,Color.rgb(0,0,255),12f) }
    }
}