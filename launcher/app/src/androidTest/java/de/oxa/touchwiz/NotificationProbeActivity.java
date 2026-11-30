package de.oxa.touchwiz;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Bundle;

/** Only packaged in the emulator's test APK. Posts synthetic channel-importance fixtures. */
public final class NotificationProbeActivity extends Activity {
    private String NORMAL, SILENT, MIN;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String run=getIntent().getStringExtra("run_id");
        NORMAL="tw_probe_normal_"+run;
        SILENT="tw_probe_silent_"+run;
        MIN="tw_probe_min_"+run;
        NotificationManager nm=getSystemService(NotificationManager.class);
        String mode=getIntent().getStringExtra("mode");
        if("clear".equals(mode)) {
            nm.cancelAll();
            nm.deleteNotificationChannel(NORMAL);
            nm.deleteNotificationChannel(SILENT);
            nm.deleteNotificationChannel(MIN);
        } else if("lower".equals(mode)) {
            nm.createNotificationChannel(new NotificationChannel(NORMAL,"Probe normal",NotificationManager.IMPORTANCE_LOW));
        } else {
            nm.createNotificationChannel(new NotificationChannel(NORMAL,"Probe normal",NotificationManager.IMPORTANCE_DEFAULT));
            nm.createNotificationChannel(new NotificationChannel(SILENT,"Probe silent",NotificationManager.IMPORTANCE_LOW));
            nm.createNotificationChannel(new NotificationChannel(MIN,"Probe min",NotificationManager.IMPORTANCE_MIN));
            if("silent".equals(mode)) {
                nm.notify(1,new Notification.Builder(this,SILENT).setSmallIcon(android.R.drawable.ic_dialog_email)
                    .setContentTitle("Synthetic silent probe").setContentText("Must not appear in S3 status bar").build());
                nm.notify(2,new Notification.Builder(this,MIN).setSmallIcon(android.R.drawable.ic_delete)
                    .setContentTitle("Synthetic minimized probe").build());
            } else if("alert".equals(mode)) {
                nm.notify(3,new Notification.Builder(this,NORMAL).setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Synthetic alert probe").build());
            }
        }
        finish();
    }
}
