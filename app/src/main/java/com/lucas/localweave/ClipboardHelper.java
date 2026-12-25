package com.lucas.localweave;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.widget.Toast;

/** 写入敏感剪贴板内容，并在到期后仅清理未被其他应用替换的内容。 */
public final class ClipboardHelper {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ClipboardHelper() { }

    public static void copySensitive(Context context, String label, String value,
                                     int clearAfterSeconds) {
        if (value == null || value.isEmpty()) {
            return;
        }
        final ClipboardManager manager =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) {
            return;
        }
        ClipData clip = ClipData.newPlainText(label, value);
        if (Build.VERSION.SDK_INT >= 33) {
            ClipDescription description = clip.getDescription();
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            description.setExtras(extras);
            clip = new ClipData(description, new ClipData.Item(value));
        }
        manager.setPrimaryClip(clip);
        Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show();
        if (clearAfterSeconds > 0) {
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    clearIfUnchanged(manager, value);
                }
            }, clearAfterSeconds * 1000L);
        }
    }

    private static void clearIfUnchanged(ClipboardManager manager, String expected) {
        if (!manager.hasPrimaryClip()) {
            return;
        }
        ClipData current = manager.getPrimaryClip();
        if (current == null || current.getItemCount() == 0) {
            return;
        }
        CharSequence text = current.getItemAt(0).getText();
        if (text == null || !expected.contentEquals(text)) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            manager.clearPrimaryClip();
        } else {
            manager.setPrimaryClip(ClipData.newPlainText("", ""));
        }
    }
}
