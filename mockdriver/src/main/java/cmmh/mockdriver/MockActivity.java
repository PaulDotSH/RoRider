package cmmh.mockdriver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.InputStream;

/**
 * am start -n PACKAGE/cmmh.mockdriver.MockActivity
 *   --es text "line;line"   text nodes, as an app with a readable tree
 *   --es image 193.png      a picture without any text, as an app that draws its own offer
 *   --ez overlay true       the picture floats over other apps instead (needs the overlay permission)
 *   --ez secure true        screenshots forbidden
 *   --ez top true           text at the top, clear of a picture floating over the bottom half
 *   --ez busy true          the text keeps changing, like a map or a countdown
 */
public class MockActivity extends Activity {
    private static View floating;

    @Override protected void onCreate(Bundle b) { super.onCreate(b); show(getIntent()); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }

    private void show(Intent i) {
        setIntent(i); // stops the ticking of the screen before
        WindowManager wm = getApplicationContext().getSystemService(WindowManager.class);
        if (floating != null) { wm.removeView(floating); floating = null; }
        if (i.getBooleanExtra("secure", false)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        String text = i.getStringExtra("text"), image = i.getStringExtra("image");
        if (i.getBooleanExtra("overlay", false) && image != null) {
            floating = picture(image);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(-1, getResources().getDisplayMetrics().heightPixels / 2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.OPAQUE);
            p.gravity = Gravity.BOTTOM;
            wm.addView(floating, p);
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
        } else if (image != null) setContentView(picture(image));
        else if (text != null) { LinearLayout l = lines(text.split(";")); if (i.getBooleanExtra("top", false)) l.setGravity(Gravity.TOP); setContentView(l); if (i.getBooleanExtra("busy", false)) tick(i, 0); }
        else menu();
    }

    private void tick(Intent i, int n) {
        if (getIntent() != i) return;
        LinearLayout l = (LinearLayout) ((android.view.ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        TextView t = n == 0 ? new TextView(this) : (TextView) l.getChildAt(l.getChildCount() - 1);
        if (n == 0) l.addView(t);
        t.setText("tick " + (n % 2 == 0 ? "a" : "b"));
        l.postDelayed(() -> tick(i, n + 1), 150);
    }

    private View picture(String name) {
        ImageView v = new ImageView(this);
        v.setBackgroundColor(Color.DKGRAY);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        try (InputStream in = getAssets().open(name)) { v.setImageBitmap(BitmapFactory.decodeStream(in)); }
        catch (Exception e) { throw new RuntimeException(e); }
        return v;
    }

    private LinearLayout lines(String[] lines) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.BOTTOM);
        l.setPadding(40, 100, 40, 160);
        for (String s : lines) { TextView t = new TextView(this); t.setText(s); t.setTextSize(18); t.setTextColor(Color.BLACK); l.addView(t); }
        return l;
    }

    private void menu() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, 120, 0, 120);
        Button bolt = new Button(this);
        bolt.setText("Text offer");
        bolt.setOnClickListener(v -> startActivity(new Intent(this, MockActivity.class).putExtra("text",
            "Comfort;24,50 lei (NET, taxe incluse);4 min • 1.6 km;Strada Exemplu 1, Timișoara;17 min • 9.2 km;Calea Demonstrației 2, Timișoara;Acceptă;Refuză")));
        l.addView(bolt);
        try {
            for (String n : getAssets().list("")) if (n.endsWith(".png")) {
                Button b = new Button(this);
                b.setText(n);
                b.setOnClickListener(v -> startActivity(new Intent(this, MockActivity.class).putExtra("image", n)));
                l.addView(b);
            }
        } catch (Exception e) { throw new RuntimeException(e); }
        ScrollView s = new ScrollView(this);
        s.addView(l);
        setContentView(s);
    }

    @Override public void onBackPressed() {
        if (getIntent().hasExtra("image") || getIntent().hasExtra("text")) { setIntent(new Intent()); show(getIntent()); } else super.onBackPressed();
    }
}
