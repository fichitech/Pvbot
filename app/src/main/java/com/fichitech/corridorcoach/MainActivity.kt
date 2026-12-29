package com.fichitech.corridorcoach

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Button
import android.widget.Toast
import com.fichitech.corridorcoach.engine.*

class MainActivity : Activity() {
    private val captureRequest=41
    private lateinit var status:TextView
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(17,19,28)); setPadding(16,24,16,16) }
        val title=TextView(this).apply { text="CORRIDOR COACH · Pvbot"; textSize=22f; setTextColor(Color.WHITE) }
        val info=TextView(this).apply { text="Автораспознавание игрового поля. Разреши захват экрана, затем вернись в игру — подсказка появится поверх неё."; textSize=14f; setTextColor(Color.LTGRAY); setPadding(0,12,0,12) }
        status=TextView(this).apply { text="Захват экрана не запущен"; textSize=14f; setTextColor(Color.rgb(110,240,185)); setPadding(0,8,0,8) }
        val start=Button(this).apply { text="Включить анализ экрана"; setOnClickListener {
            if(!Settings.canDrawOverlays(this@MainActivity)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this@MainActivity,"Разреши отображение поверх других приложений и нажми кнопку ещё раз",Toast.LENGTH_LONG).show()
            } else {
                val mgr=getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(mgr.createScreenCaptureIntent(),captureRequest)
            }
        } }
        val stop=Button(this).apply { text="Остановить анализ"; setOnClickListener { stopService(Intent(this@MainActivity,ScreenCaptureService::class.java)); status.text="Анализ остановлен" } }
        val board=BoardView(this)
        val advice=TextView(this).apply { textSize=16f; setTextColor(Color.rgb(110,240,185)); setPadding(4,12,4,8) }
        fun refresh(){ val r=GameEngine.recommend(board.state); advice.text="Твой путь: ${r.myDistance} · Путь соперника: ${r.opponentDistance}\n${r.reason}" }
        board.onChange={refresh()}
        root.addView(title); root.addView(info); root.addView(start); root.addView(stop); root.addView(status)
        root.addView(board,LinearLayout.LayoutParams(-1,0,1f)); root.addView(advice)
        setContentView(root); refresh()
    }
    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==captureRequest && resultCode==RESULT_OK && data!=null) {
            val i=Intent(this,ScreenCaptureService::class.java).putExtra("resultCode",resultCode).putExtra("data",data)
            startForegroundService(i)
            status.text="Захват активен · распознавание выполняется"
        }
    }
}

private class BoardView(context:android.content.Context):View(context) {
    var state=GameState(); var onChange:(()->Unit)?=null; private val p=Paint(3)
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas); val cell=minOf(width,height)/9f; val ox=(width-cell*9)/2f; val oy=(height-cell*9)/2f
        for(r in 0..8) for(c in 0..8) { p.color=if(r==0) Color.rgb(28,92,68) else if(r==8) Color.rgb(115,75,31) else Color.rgb(65,78,91); canvas.drawRoundRect(ox+c*cell+3,oy+r*cell+3,ox+(c+1)*cell-3,oy+(r+1)*cell-3,12f,12f,p) }
        for(w in state.walls) { p.color=Color.rgb(224,155,55); val x=ox+w.col*cell; val y=oy+w.row*cell; if(w.orientation==WallOrientation.HORIZONTAL) canvas.drawRoundRect(x+2,y+cell-5,x+cell*2-2,y+cell+5,5f,5f,p) else canvas.drawRoundRect(x+cell-5,y+2,x+cell+5,y+cell*2-2,5f,5f,p) }
        fun player(c:Cell,color:Int){p.color=color;canvas.drawCircle(ox+(c.col+.5f)*cell,oy+(c.row+.5f)*cell,cell*.31f,p)}
        player(state.me,Color.rgb(60,235,165)); player(state.opponent,Color.rgb(255,195,70))
    }
    override fun onTouchEvent(e:MotionEvent):Boolean { if(e.action==MotionEvent.ACTION_UP){val cell=minOf(width,height)/9f;val ox=(width-cell*9)/2f;val oy=(height-cell*9)/2f;val c=((e.x-ox)/cell).toInt();val r=((e.y-oy)/cell).toInt();if(r in 0..8&&c in 0..8){val t=Cell(r,c);if(t in GameEngine.legalMoves(state,state.me,state.opponent)){state=state.copy(me=t);invalidate();onChange?.invoke()}};return true};return true }
}
