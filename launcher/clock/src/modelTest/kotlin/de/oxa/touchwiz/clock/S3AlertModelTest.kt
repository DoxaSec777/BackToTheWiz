package de.oxa.touchwiz.clock

import kotlin.math.abs

fun main() {
    var count=0
    fun expect(value:Boolean,message:String) { check(value) { message }; count++ }
    fun near(a:Float,b:Float)=abs(a-b)<0.01f
    // AnalogClock.onDraw: 07:30:15 -> hour 225.125 deg, minute 181.5 deg, second 90 deg
    val angles=S3AlertModel.angles(7,30,15)
    expect(near(angles[0],225.125f) && near(angles[1],181.5f) && near(angles[2],90f),"original hand angles")
    expect(near(S3AlertModel.angles(19,0,0)[0],210f),"24h hour hand uses 12-hour dial")
    // AnalogClock keeps the real 374x544 dial aspect instead of stretching a phantom 644px bitmap.
    expect(near(S3AlertModel.dialScale(374f,544f,374f,544f),1f),"real dial keeps its 374x544 aspect")
    expect(near(S3AlertModel.dialScale(800f,900f,374f,644f),1f),"dial not enlarged")
    // AlarmSlidingTab: dismiss remains centred; with snooze S Duos places handles 50 dp from each edge.
    val single=S3AlertModel.handles(720f,false)
    expect(single.size==1 && near(single[0],360f),"single dismiss handle centred")
    val pair=S3AlertModel.handles(1008f,true)
    expect(pair.size==2 && near(pair[0],1008f*50f/320f) && near(pair[1],1008f-1008f*50f/320f),"S Duos snooze handle positions")
    expect(!S3AlertModel.triggered(30f,40f,60f) && S3AlertModel.triggered(60f,45f,60f),"only leaving the large circle triggers")
    expect(near(S3AlertModel.scale(448f,997f),448f/320f) && near(S3AlertModel.scale(400f,600f),600f/533f),"layout scale keeps 320x533 S Duos composition")
    // GT-S7562 480x800 portrait branch: setHandsOffset(0,-28); scale with actual dial intrinsic width.
    expect(near(S3AlertModel.handOffsetY(294f),-28f),"S Duos portrait pivot uses original -28px, not S3 -42")
    expect(near(S3AlertModel.handOffsetY(588f),-56f),"hand pivot scales with actual drawable density")
    println("S3AlertModel: $count assertions passed")
}
