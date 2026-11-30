package de.oxa.touchwiz;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.view.RoundedCorner;
import android.view.WindowInsets;
import de.oxa.touchwiz.status.S3StatusBarView;
import de.oxa.touchwiz.status.WifiActivity;
import de.oxa.touchwiz.status.NotificationIconPolicy;
import de.oxa.touchwiz.status.StatusBarGeometry;
import de.oxa.touchwiz.ui.Corners;
import de.oxa.touchwiz.ui.WindyRenderer;
import de.oxa.touchwiz.core.TwCore;
import org.json.JSONObject;

/** Dependency-free device tests: am instrument -w PACKAGE.test/de.oxa.touchwiz.StatusBarChecks. */
public final class StatusBarChecks extends Instrumentation {
    private int passed;
    private String sduosGroup;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        sduosGroup = arguments == null ? null : arguments.getString("sduos");
        start();
    }

    private void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        passed++;
    }

    @Override public void onStart() {
        if (sduosGroup != null) {
            new SduosStyleChecks(this).run(sduosGroup);
            return;
        }
        Bundle result = new Bundle();
        try {
            runOnMainSync(() -> {
                check(StatusBarGeometry.height(149,149,54,true)==54,"landscape uses observed native bar, not stale portrait camera inset");
                check(StatusBarGeometry.height(54,149,0,true)==54,"landscape fallback ignores portrait camera height");
                check(StatusBarGeometry.height(149,149,149,false)==149,"portrait cutout-safe height remains unchanged");
                check(StatusBarGeometry.height(72,144,72,false)==144,"portrait cutout emulation retains safe area");
                check(!NotificationIconPolicy.shouldShow(2,false,true,false,false), "silent LOW notification has no status icon");
                check(!NotificationIconPolicy.shouldShow(1,false,true,false,false), "MIN notification has no status icon");
                check(!NotificationIconPolicy.shouldShow(0,false,true,false,false), "blocked notification has no status icon");
                check(NotificationIconPolicy.shouldShow(3,false,true,false,false), "default alert notification retains icon");
                check(NotificationIconPolicy.shouldShow(4,false,true,false,false), "high alert notification retains icon");
                check(!NotificationIconPolicy.shouldShow(4,true,true,false,false), "ambient notification stays hidden");
                check(!NotificationIconPolicy.shouldShow(4,false,false,false,false), "unknown ranking fails closed");
                check(!NotificationIconPolicy.shouldShow(4,false,true,true,false), "group summary stays hidden");
                check(!NotificationIconPolicy.shouldShow(4,false,true,false,true), "DND status-icon suppression respected");
                WifiActivity traffic = new WifiActivity();
                check(traffic.sample("wlan0",100,100) == 0, "first WLAN sample is idle");
                check(traffic.sample("wlan0",200,100) == 1, "WLAN RX activates down arrow");
                check(traffic.sample("wlan0",200,220) == 2, "WLAN TX activates up arrow");
                check(traffic.sample("wlan0",400,420) == 3, "WLAN duplex activates both arrows");
                check(traffic.sample("wlan0",400,420) == 0, "no WLAN traffic returns idle");
                check(traffic.sample("wlan1",900,900) == 0, "interface switch resets baseline");
                check(traffic.sample(null,1000,1000) == 0, "no interface never invents traffic");
                check(traffic.sample("wlan1",1000,1000) == 0, "missing interface clears stale baseline");
                check(traffic.sample("wlan1",-1,-1) == 0, "unsupported counters are idle");
                check(traffic.sample("wlan1",500,500) == 0, "reappearing counters start idle");
                WindowInsets insets = new WindowInsets.Builder()
                    .setRoundedCorner(RoundedCorner.POSITION_TOP_LEFT, new RoundedCorner(0,115,115,115))
                    .setRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT, new RoundedCorner(1,115,893,115))
                    .setRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT, new RoundedCorner(2,115,893,2129))
                    .setRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT, new RoundedCorner(3,115,115,2129))
                    .build();
                int[] middle = Corners.INSTANCE.bandInsets(insets, 200f, 2000f, 1008);
                check(middle[0] == 0 && middle[1] == 0, "middle is clear");
                int[] top = Corners.INSTANCE.bandInsets(insets, 0f, 50f, 1008);
                check(top[0] == 115 && top[1] == 115, "top edge reserves corner radius");
                int[] strip = Corners.INSTANCE.bandInsets(insets, 92.75f, 149f, 1008);
                check(strip[0] == 3 && strip[1] == 3, "Pixel slim strip has 3px corner inset");
                int[] bottom = Corners.INSTANCE.bandInsets(insets, 2129f, 2244f, 1008);
                check(bottom[0] == 115 && bottom[1] == 115, "bottom edge reserves corner radius");
                int[] empty = Corners.INSTANCE.bandInsets(null, 0f, 149f, 1008);
                check(empty[0] == 0 && empty[1] == 0, "missing corners have no invented padding");
                {
                    Context ctx = getTargetContext();
                    float density = ctx.getResources().getDisplayMetrics().density;
                    S3StatusBarView view = new S3StatusBarView(ctx);
                    int width = Math.round(448f * density);
                    int height = Math.round(66.22222f * density);
                    view.layout(0,0,width,height);
                    Bitmap image = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                    view.draw(new Canvas(image));
                    int topColor=image.getPixel(width/2,0);
                    int bottomColor=image.getPixel(width/2,height-1);
                    check(Color.red(topColor)>12 && Color.blue(topColor)>Color.red(topColor), "camera area is softly tinted rather than black");
                    check(Color.alpha(bottomColor)==255 && Color.blue(bottomColor)>Color.red(bottomColor), "opaque tinted background covers stock system icons");
                    int largestStep=0;
                    for(int y=1;y<height;y++) {
                        int a=image.getPixel(width/2,y-1), b=image.getPixel(width/2,y);
                        largestStep=Math.max(largestStep,Math.max(Math.abs(Color.red(a)-Color.red(b)),Math.max(Math.abs(Color.green(a)-Color.green(b)),Math.abs(Color.blue(a)-Color.blue(b)))));
                    }
                    check(largestStep<=2, "one continuous surface has no hard black-to-grey band");
                    Bitmap clockCrop = Bitmap.createBitmap(image, Math.max(0,width-Math.round(80*density)),0,Math.round(80*density),height);
                    int minY=height,maxY=-1;
                    for(int y=0;y<clockCrop.getHeight();y++) for(int x=0;x<clockCrop.getWidth();x++) {
                        int c=clockCrop.getPixel(x,y);
                        if(Color.red(c)>65 && Math.abs(Color.red(c)-Color.green(c))<3 && Math.abs(Color.green(c)-Color.blue(c))<3) { minY=Math.min(minY,y); maxY=Math.max(maxY,y); }
                    }
                    check(maxY-minY+1 <= 18*density+2, "clock remains at most 18dp tall");
                    image.recycle();
                    clockCrop.recycle();
                }
                {
                    Context ctx=getTargetContext();
                    WindyRenderer renderer=WindyRenderer.load(ctx);
                    check(renderer.getBitmapCount()>=40,"original WeatherWall textures are packaged and decoded");
                    Bitmap day=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);
                    Bitmap later=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);
                    Bitmap night=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);
                    renderer.draw(new Canvas(day),720,1280,0.0,0,true);
                    check(day.getPixel(20,20)!=Color.BLACK,"windmill scene draws original sky instead of empty black surface");
                    renderer.draw(new Canvas(later),720,1280,1.0,0,true);
                    int changes=0;
                    for(int y=100;y<1000;y+=3)for(int x=0;x<720;x+=3)if(day.getPixel(x,y)!=later.getPixel(x,y))changes++;
                    check(changes>500,"windmill blades and clouds visibly animate over time");
                    renderer.draw(new Canvas(night),720,1280,0.0,0,false);
                    check(day.getPixel(20,20)!=night.getPixel(20,20),"day and night use different original skies");
                    try {
                        JSONObject scene=new JSONObject(TwCore.windyScene(720f,1280f,0,true));
                        check(scene.getBoolean("ok") && scene.getJSONObject("scene").getJSONArray("mills").length()==7,"JNI supplies original portrait windmill geometry");
                        for(String name:new String[]{"day","night"}) {
                            try(java.io.FileOutputStream out=ctx.openFileOutput("windy_test_"+name+".png",Context.MODE_PRIVATE)) {
                                (name.equals("day")?day:night).compress(Bitmap.CompressFormat.PNG,100,out);
                            }
                        }
                    } catch(Exception e) {throw new RuntimeException(e);}
                    day.recycle();later.recycle();night.recycle();
                }
            });
            result.putString("stream", "StatusBarChecks: " + passed + " assertions passed\n");
            result.putInt("passed", passed);
            finish(-1, result);
        } catch (Throwable e) {
            result.putString("stream", "FAIL: " + e.toString() + "\n");
            finish(0, result);
        }
    }
}
