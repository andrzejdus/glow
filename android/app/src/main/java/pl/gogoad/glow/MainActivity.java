package pl.gogoad.glow;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.lifecycle.Lifecycle;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.WebViewListener;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(DebuggingPlugin.class);
        registerPlugin(BackgroundPlugin.class);
        registerPlugin(LocalePlugin.class);
        registerPlugin(SessionFilesPlugin.class);
        // With "Debugging from a computer" on, the bridge starts inspectable and logging, so the
        // first moments (auto-connect, the first device reads) can be watched too.
        if (DebuggingPlugin.isEnabled(this)) config = DebuggingPlugin.debuggingConfig(this);
        // After super: BridgeActivity first swaps the launch (splash) theme for AppTheme.NoActionBar.
        // Enabling edge-to-edge before that builds the window with the splash theme, which adds an
        // action bar with the splash drawable as its background over the top of the page.
        super.onCreate(savedInstanceState);
        // Transparent status and navigation bars with no contrast scrim on every Android version,
        // dark icons in light mode and light icons in dark mode; the page pads itself with the
        // safe-area insets Capacitor injects.
        SystemBarStyle bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT);
        EdgeToEdge.enable(this, bars, bars);
        bridge.addWebViewListener(pageGone);
    }

    /**
     * The page runs in a process of its own, which can crash (out of memory, say) or be taken back
     * by Android when memory is short. Left unhandled, Android then ends the whole app, and the
     * background recorder with it. Handled, only this screen goes: on screen it starts again; off
     * screen it closes, the recorder carries on, and Glow starts afresh when it is next opened.
     * (Starting the page again off screen would take the device back from the recorder.)
     */
    private final WebViewListener pageGone = new WebViewListener() {
        @Override
        public boolean onRenderProcessGone(WebView webView, RenderProcessGoneDetail detail) {
            boolean crashed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && detail.didCrash();
            boolean onScreen = getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
            Log.w("Glow", "the page's process " + (crashed ? "crashed" : "was taken back") + (onScreen ? ": starting again" : ": closing"));
            // The dead page's view is of no use to anyone, and nothing else lets go of what it holds.
            if (webView.getParent() instanceof ViewGroup) ((ViewGroup) webView.getParent()).removeView(webView);
            webView.destroy();
            if (onScreen) recreate();
            else finish();
            return true;
        }
    };
}
