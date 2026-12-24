package io.github.dhbhojani12.pooldrive;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/** Android delivers the callback only when a launcher pins the shortcut. */
public class FolderShortcutPinnedReceiver extends BroadcastReceiver {
    static final String PINNED = "io.github.dhbhojani12.pooldrive.FOLDER_PINNED";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !PINNED.equals(intent.getAction())) return;
        Toast.makeText(context, "Folder shortcut added to Home screen", Toast.LENGTH_LONG).show();
    }
}
