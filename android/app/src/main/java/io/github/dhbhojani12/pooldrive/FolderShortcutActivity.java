package io.github.dhbhojani12.pooldrive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.TreeSet;

/** Handles explicit, user-initiated pin requests from PoolDrive's website. */
public class FolderShortcutActivity extends Activity {
    static final String OPEN_FOLDER = "io.github.dhbhojani12.pooldrive.OPEN_FOLDER";
    static final String EXTRA_FOLDER_IDS = "folder_ids";

    // Identifiers only: never accept an arbitrary URL, account email or token.
    static String validatedIds(String input) {
        if (input == null || input.isEmpty() || input.length() > 2000) return null;
        String[] entries = input.split(",", -1);
        if (entries.length > 32) return null;
        TreeSet<String> ids = new TreeSet<>();
        for (String id : entries) {
            if (!id.matches("[A-Za-z0-9_-]{10,160}")) return null;
            ids.add(id);
        }
        return android.text.TextUtils.join(",", ids);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        if (!Intent.ACTION_VIEW.equals(getIntent().getAction()) || uri == null ||
                !"pooldrive".equals(uri.getScheme()) || !"shortcut".equals(uri.getAuthority()) ||
                !(uri.getPath() == null || uri.getPath().isEmpty()) ||
                uri.getQuery() == null || uri.toString().length() > 5000) {
            finish();
            return;
        }
        String ids = validatedIds(uri.getQueryParameter("ids"));
        String name = uri.getQueryParameter("name");
        if (ids == null || name == null || name.trim().isEmpty()) {
            message("Invalid folder shortcut");
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            message("Home screen shortcuts require Android 8 or newer. Use a browser bookmark instead.");
            return;
        }
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        if (manager == null || !manager.isRequestPinShortcutSupported()) {
            message("Your launcher does not support pinned shortcuts. Copy the folder link instead.");
            return;
        }
        String cleaned = name.trim().replaceAll("[\\p{Cntrl}]", " ");
        if (cleaned.isEmpty()) cleaned = "PoolDrive folder";
        final String label = truncate(cleaned, 40);
        new AlertDialog.Builder(this)
                .setTitle("Add PoolDrive shortcut?")
                .setMessage("Open “" + label + "” directly from your Home screen. The folder stays private.")
                .setNegativeButton("Cancel", (dialog, which) -> finish())
                .setPositiveButton("Add", (dialog, which) -> pin(manager, ids, label))
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private static String truncate(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s :
                s.substring(0, s.offsetByCodePoints(0, max - 1)) + "…";
    }

    private void pin(ShortcutManager manager, String ids, String label) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) { finish(); return; }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(ids.getBytes(StandardCharsets.UTF_8));
            StringBuilder key = new StringBuilder("folder-");
            for (byte b : digest) key.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
            Intent open = new Intent(this, StartActivity.class)
                    .setAction(OPEN_FOLDER)
                    .putExtra(EXTRA_FOLDER_IDS, ids)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            ShortcutInfo shortcut = new ShortcutInfo.Builder(this, key.toString())
                    .setActivity(new android.content.ComponentName(this, StartActivity.class))
                    .setShortLabel(truncate(label, 25))
                    .setLongLabel(label)
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_folder_shortcut))
                    .setIntent(open)
                    .build();
            if (!manager.requestPinShortcut(shortcut, null)) {
                message("Could not request a Home screen shortcut. Copy the folder link instead.");
                return;
            }
            // The launcher handles the final confirmation; don't report success before it does.
            finish();
        } catch (Exception e) {
            message("Could not request a Home screen shortcut. Copy the folder link instead.");
        }
    }

    private void message(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        finish();
    }
}
