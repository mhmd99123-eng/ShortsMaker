package com.mohammed.shorts;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Shows the error log with copy / share / clear. */
public final class LogActivity extends Activity {
  private TextView body;

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    LinearLayout root = Ui.column(this);
    root.setBackgroundColor(Ui.BG);
    root.setPadding(Ui.dp(this, 16), Ui.dp(this, 30), Ui.dp(this, 16), Ui.dp(this, 20));
    setContentView(root);
    LinearLayout bar = Ui.row(this);
    bar.addView(Ui.iconButton(this, "back", "رجوع", this::finish), new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
    TextView t = Ui.title(this, "سجل الأخطاء", 18);
    LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
    tl.setMarginStart(Ui.dp(this, 12));
    bar.addView(t, tl);
    root.addView(bar);
    root.addView(Ui.text(this, "إذا صار خطأ، انسخ السجل وأرسله عشان أعرف المشكلة بالضبط.", 13, Ui.MUTED), Ui.lp(-1, -2, Ui.dp(this, 10)));
    ScrollView scroll = new ScrollView(this);
    scroll.setBackground(Ui.outlined(Ui.CARD, Ui.STROKE, Ui.dp(this, 16), Ui.dp(this, 1)));
    body = Ui.text(this, "", 11, Ui.TEXT);
    body.setTypeface(Typeface.MONOSPACE);
    body.setTextIsSelectable(true);
    body.setTextDirection(View.TEXT_DIRECTION_LTR);
    body.setGravity(Gravity.START);
    body.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout actions = Ui.row(this);
    actions.addView(Ui.primary(this, "نسخ", "copy", this::copy), new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1);
    sl.setMarginStart(Ui.dp(this, 8));
    actions.addView(Ui.ghost(this, "مشاركة", "export", this::share), sl);
    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1);
    cl.setMarginStart(Ui.dp(this, 8));
    actions.addView(Ui.ghost(this, "مسح", "trash", () -> { ErrorLog.clear(this); load(); }), cl);
    root.addView(actions, Ui.lp(-1, -2, Ui.dp(this, 12)));
    load();
  }

  private void load() {
    body.setText(ErrorLog.read(this));
  }

  private void copy() {
    ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("ShortsMaker log", body.getText()));
    Ui.toast(this, "انسخ السجل ✓");
  }

  private void share() {
    startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body.getText().toString()), "مشاركة السجل"));
  }
}
