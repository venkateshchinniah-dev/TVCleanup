package com.tvguard.youtubelock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts WatchdogService automatically after TV reboot or app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            WatchdogService.startIfReady(context);
        }
    }
}
