package com.fichitech.corridorcoach.recognition

import android.media.Image
import kotlin.math.max
import kotlin.math.min

object ScreenAnalyzer {
    data class Result(val found:Boolean,val confidence:Int,val details:String)
    fun analyze(image:Image):Result {
        val plane=image.planes.firstOrNull() ?: return Result(false,0,"Нет изображения")
        val w=image.width; val h=image.height; val pixel=plane.pixelStride; val row=plane.rowStride
        val buffer=plane.buffer
        fun rgb(x:Int,y:Int):Int {
            val i=y*row+x*pixel
            if(i+2>=buffer.limit()) return 0
            return (buffer.get(i).toInt() and 255) shl 16 or ((buffer.get(i+1).toInt() and 255) shl 8) or (buffer.get(i+2).toInt() and 255)
        }
        var greenY=-1; var orangeY=-1; var greenBest=0; var orangeBest=0
        for(y in 0 until h step 3) {
            var g=0; var o=0
            for(x in 0 until w step 4) {
                val c=rgb(x,y); val r=(c shr 16) and 255; val gg=(c shr 8) and 255; val b=c and 255
                if(gg>105 && gg>r*1.35 && gg>b*1.15) g++
                if(r>145 && r>gg*1.25 && gg>b*1.2) o++
            }
            if(g>greenBest){greenBest=g;greenY=y}
            if(o>orangeBest){orangeBest=o;orangeY=y}
        }
        val threshold=max(8,w/90)
        val found=greenBest>threshold && orangeBest>threshold && greenY>=0 && orangeY>greenY
        if(!found) return Result(false,0,"Не найдены зелёная и оранжевая целевые линии")
        val separation=orangeY-greenY
        val confidence=min(98,60+(min(greenBest,orangeBest)*100/w).coerceAtMost(38))
        return Result(true,confidence,"Целевые линии обнаружены, расстояние между ними: $separation px")
    }
}