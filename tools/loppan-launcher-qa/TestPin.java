package test.loppan.launcher;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.os.Bundle;
import android.util.Log;
public class TestPin extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().post(() -> {
            boolean result = AppWidgetManager.getInstance(this).requestPinAppWidget(
                new ComponentName("se.familjekalender.app", "se.familjekalender.app.FamilyCalendarWidget"),
                null, null);
            Log.i("LoppanLaunchTest", "pinRequested=" + result);
        });
    }
}
