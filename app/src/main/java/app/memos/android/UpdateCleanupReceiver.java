package app.memos.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class UpdateCleanupReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (UpdateManager.ACTION_CLEANUP_CHECK.equals(intent.getAction())) {
            UpdateManager.handleCleanupCheck(context, intent);
            return;
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            UpdateManager.cleanupAllUpdateFiles(context);
        }
    }
}