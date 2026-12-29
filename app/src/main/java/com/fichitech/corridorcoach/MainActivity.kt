package com.fichitech.corridorcoach

import android.app.Activity
import android.os.Bundle
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.fichitech.corridorcoach.engine.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(17,19,28)); setPadding(16,24,16,16) }
        val title=TextView(this).apply { text="CORRIDOR COACH  ·  Pvbot"; textSize=22f; setTextColor(Color.WHITE) }
        val info=TextView(this).apply { text="Демо движка: выбери клетку для перемещения. Стены и распознавание экрана подключаются следующими модулями."; textSize=14f; setTextColor(Color.LTGRAY); setPadding(0,12,0,12) }
        val board=BoardView()
        val advice=TextView(this).apply { textSize=16f; setTextColor(Color.rgb(110,240,185)); setPadding(4,16,4,8) }
        val action=TextView(this).apply { textSize=15f; setTextColor(Color.WHITE); setPadding(4,8,4,8) }
        fun refresh() { val r=GameEngine.recommend(board.state); advice.text="Твой путь: ${r.myDistance} · Путь соперника: ${r.opponentDistance}"; action.text=r.reason+"\n"+(r.move?.let{"Ход: ${it.row+1}, ${it.col+1}"} ?: r.wall?.let{"Стена: ${it.orientation}, ${it.row+1}, ${it.col+1}"} ?: "Нет рекомендации") }
        board.onChange={refresh()}
        root.addView(title); root.addView(info); root.addView(board,LinearLayout.LayoutParams(-1,0,1f)); root.addView(advice); root.addView(action)
        setContentView(root); refresh()
    }
}

private class BoardView : View {
    var state=GameState()
    var onChange:(()->Unit)?=null
    private val p=Paint(3)
    constructor(context: android.content.Context):super(context)
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cell=minOf(width,height)/9f
        val ox=(width-cell*9)/2f; val oy=(height-cell*9)/2f
        for(r in 0..8) for(c in 0..8) {
            p.color=if(r==0) Color.rgb(28,92,68) else if(r==8) Color.rgb(115,75,31) else Color.rgb(65,78,91)
            canvas.drawRoundRect(ox+c*cell+3,oy+r*cell+3,ox+(c+1)*cell-3,oy+(r+1)*cell-3,12f,12f,p)
        }
        for(w in state.walls) {
            p.color=Color.rgb(224,155,55)
            val x=ox+w.col*cell; val y=oy+w.row*cell
            if(w.orientation==WallOrientation.HORIZONTAL) canvas.drawRoundRect(x+2,y+cell-5,x+cell*2-2,y+cell+5,5f,5f,p)
            else canvas.drawRoundRect(x+cell-5,y+2,x+cell+5,y+cell*2-2,5f,5f,p)
        }
        fun player(c:Cell,color:Int) { p.color=color; canvas.drawCircle(ox+(c.col+.5f)*cell,oy+(c.row+.5f)*cell,cell*.31f,p) }
        player(state.me,Color.rgb(60,235,165)); player(state.opponent,Color.rgb(255,195,70))
        p.color=Color.WHITE; p.textSize=cell*.22f; canvas.drawText("YOU",ox+4,oy+cell*.27f,p)
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        if(e.action==MotionEvent.ACTION_UP) {
            val cell=minOf(width,height)/9f; val ox=(width-cell*9)/2f; val oy=(height-cell*9)/2f
            val c=((e.x-ox)/cell).toInt(); val r=((e.y-oy)/cell).toInt()
            if(r in 0..8 && c in 0..8) { val target=Cell(r,c); if(target in GameEngine.legalMoves(state,state.me,state.opponent)) { state=state.copy(me=target); invalidate(); onChange?.invoke() } }
            return true
        }
        return true
    }
}
