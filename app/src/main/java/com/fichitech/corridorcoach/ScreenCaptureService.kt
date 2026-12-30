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
    // Keep the last valid drawing when board detection briefly fails.
    @Volatile private var lastValidHint:AdviceHint?=null
    private val wallOwnershipLock=Any()
    private var lastTrackedResult:ScreenAnalyzer.Result?=null
    private var previousTurn:Boolean?=null
    // Quoridor walls are permanent during a game. Keep a temporal board model:
    // a one-frame recognition miss must not erase a wall or change its owner.
    private val pendingWallHits=mutableMapOf<com.fichitech.corridorcoach.engine.Wall,Int>()
    // Confirmed Quoridor walls are permanent for the whole capture session.
    // A turn animation or a missed camera frame must never erase them.
    private val knownWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val myPlacedWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val opponentPlacedWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val unattributedWalls=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val analysisExecutor=Executors.newSingleThreadExecutor()
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        lastMyWallsLeft=null; lastOpponentWallsLeft=null; lastObservation=null; lastValidHint=null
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

    // A wall is confirmed after three independent observations. Missed frames
    // do not erase accumulated evidence: animation can hide a plank temporarily.
    private fun trackWallOwnership(result:ScreenAnalyzer.Result):WallOwnershipSnapshot =
        synchronized(wallOwnershipLock) {
            if(lastTrackedResult === result) {
                return@synchronized WallOwnershipSnapshot(
                    knownWalls.toSet(), myPlacedWalls.toSet(),
                    opponentPlacedWalls.toSet(), unattributedWalls.toSet()
                )
            }
            val oldTurn=previousTurn
            // Keep pending evidence across missed frames; only confirmed walls are permanent.
            val newlyConfirmed=mutableSetOf<com.fichitech.corridorcoach.engine.Wall>()
            for(wall in result.walls) {
                if(wall in knownWalls) continue
                val hits=(pendingWallHits[wall] ?: 0)+1
                pendingWallHits[wall]=hits
                if(hits>=3) newlyConfirmed.add(wall)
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
        // Render walls detected in the current frame immediately. The temporal
        // ownership model remains useful for route stability, but requiring
        // three hits before drawing made real, stationary walls appear missing.
        val visibleWalls = ownership.all + result.walls
        val boardDetails = if (result.found)
            "Сетка 9×9; стен в модели: ${ownership.all.size} (в кадре: ${result.walls.size}); фишки: ${result.myMarkers.size}/${result.opponentMarkers.size}"
            else result.details
        // This build is in wall-recognition mode: do not generate or draw
        // hypothetical wall placements. Only confirmed walls from the screen
        // are shown, all in neutral gray regardless of ownership.
        if (result.found && result.myMarkers.size == 1 && result.opponentMarkers.size == 1) {
            val state = GameState(
                me = result.myMarkers.single().cell,
                opponent = result.opponentMarkers.single().cell,
                walls = visibleWalls,
                myWallsLeft = lastMyWallsLeft ?: 10,
                opponentWallsLeft = lastOpponentWallsLeft ?: 10
            )
            val myRoute = GameEngine.shortestPath(state, state.me, state.myGoalRow, state.opponent)
            val opponentRoute = GameEngine.shortestPath(state, state.opponent, state.opponentGoalRow, state.me)
            hint = AdviceHint(
                result.boardLeft, result.boardTop, result.boardRight, result.boardBottom,
                null, null, visibleWalls, emptySet(), emptySet(),
                result.myMarkers.single().cell, result.opponentMarkers.single().cell,
                myRoute, opponentRoute
            )
        } else if (result.found) {
            hint = AdviceHint(
                result.boardLeft, result.boardTop, result.boardRight, result.boardBottom,
                null, null, visibleWalls, emptySet(), emptySet(),
                result.myMarkers.singleOrNull()?.cell, result.opponentMarkers.singleOrNull()?.cell,
                emptyList(), emptyList()
            )
        }
        // A brief loss of board bounds must not clear the overlay. Keep drawing
        // the last valid board snapshot until a new valid frame replaces it.
        if (result.found) {
            if (hint != null) lastValidHint = hint
        } else {
            hint = lastValidHint
        }
        val message = if (!result.found) {
            "Corridor Coach · поиск поля 9×9…\n${boardDetails}"
        } else if (result.myMarkers.size != 1 || result.opponentMarkers.size != 1) {
            "Поле найдено · ${result.confidence}%\n${boardDetails}\nНеоднозначно определены фишки."
        } else {
            val state = GameState(
                me = result.myMarkers.single().cell,
                opponent = result.opponentMarkers.single().cell,
                walls = ownership.all
            )
            val myDistance = GameEngine.distance(state, state.me, state.myGoalRow, state.opponent)
            val opponentDistance = GameEngine.distance(state, state.opponent, state.opponentGoalRow, state.me)
            "Поле распознано · ${result.confidence}%\n${boardDetails}\n" +
                "Твой путь: $myDistance · соперник: $opponentDistance\n" +
                "Распознавание преград: только найденные на поле, подсветка серая."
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
        // Draw only the perimeter of each detected two-cell plank. The
        // transparent interior leaves the board visible; the contour follows
        // the exact grid slot returned by ScreenAnalyzer rather than painting
        // an entire cell or a broad gray bar.
        h.walls.forEach { wall ->
            val centerX = left + (wall.col + 1f) * cw
            val centerY = top + (wall.row + 0.5f) * ch
            val halfLength: Float
            val halfThickness: Float
            val bounds: RectF
            if (wall.orientation == com.fichitech.corridorcoach.engine.WallOrientation.HORIZONTAL) {
                halfLength = cw * 0.88f
                halfThickness = maxOf(2.5f, ch * 0.085f)
                bounds = RectF(centerX - halfLength, centerY - halfThickness,
                    centerX + halfLength, centerY + halfThickness)
            } else {
                halfLength = ch * 0.88f
                halfThickness = maxOf(2.5f, cw * 0.085f)
                bounds = RectF(centerX - halfThickness, centerY - halfLength,
                    centerX + halfThickness, centerY + halfLength)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(2f, minOf(cw, ch) * 0.035f)
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = Color.rgb(205, 210, 220)
            canvas.drawRoundRect(bounds, minOf(cw, ch) * 0.045f,
                minOf(cw, ch) * 0.045f, paint)

            // Keep the subtle center marker to make wall localization easy to verify.
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(105, 255, 80, 170)
            canvas.drawCircle(centerX, centerY, minOf(cw, ch) * 0.055f, paint)
        }
        // Draw both shortest routes from the same board snapshot. Green is our
        // route to the top; orange is the opponent route to the bottom.
        // Do not draw the board contour: its bottom edge looks like a detected
        // horizontal wall on an empty row. Only detected wall segments are gray.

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
        // No hypothetical move or wall-placement markers in wall-recognition mode.
    }
}