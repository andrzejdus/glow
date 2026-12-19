package pl.gogoad.glow;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Starts the background recorder after the phone starts and after Glow is updated: both end the
 * process it ran in, and Android does not start it again by itself. Background.sync() does nothing
 * unless background recording is on. Android lets an app start a foreground service from these two
 * broadcasts, even from the background.
 */
public class StartReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        if (!Background.enabled(context)) return;
        Background.note(context, Intent.ACTION_BOOT_COMPLETED.equals(action) ? "the phone started" : "Glow was updated");
        Background.sync(context);
    }
}
