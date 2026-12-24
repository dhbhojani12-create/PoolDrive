package io.github.dhbhojani12.pooldrive;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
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
        Intent request = getIntent();
        String ids = null, name = null;
        if (Intent.ACTION_VIEW.equals(request.getAction())) {
            Uri uri = request.getData();
            if (uri != null && "pooldrive".equals(uri.getScheme()) &&
                    "shortcut".equals(uri.getAuthority()) &&
                    (uri.getPath() == null || uri.getPath().isEmpty() || "/".equals(uri.getPath())) &&
                    uri.getQuery() != null && uri.toString().length() <= 5000) {
                ids = validatedIds(uri.getQueryParameter("ids"));
                name = uri.getQueryParameter("name");
            }
        } else if (Intent.ACTION_SEND.equals(request.getAction()) &&
                "text/plain".equals(request.getType())) {
            CharSequence text = request.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String[] parts = text == null || text.length() > 5000 ? new String[0] : text.toString().trim().split("\\r?\\n", -1);
            // The web app deliberately sends this marker, one safe label and a
            // private PoolDrive HTTPS fragment. Do not treat ordinary shares as shortcuts.
            int marker = parts.length == 4 && "Create PoolDrive shortcut".equals(parts[0]) ? 1 : 0;
            if (parts.length == marker + 3 && "PoolDrive folder shortcut".equals(parts[marker])) {
                Uri url = Uri.parse(parts[marker + 2].trim());
                Uri expected = Uri.parse(getString(R.string.launchUrl));
                String fragment = url.getFragment();
                if ("https".equals(url.getScheme()) &&
                        expected.getAuthority().equals(url.getAuthority()) &&
                        expected.getPath().equals(url.getPath()) &&
                        url.getQuery() == null && fragment != null && fragment.startsWith("folder=")) {
                    ids = validatedIds(fragment.substring("folder=".length()));
                    name = parts[marker + 1];
                }
            }
        }
        if (ids == null || name == null || name.trim().isEmpty()) {
            message("Invalid PoolDrive folder shortcut. Create it from the folder's menu.");
            return;
        }
        final String folderIds = ids;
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
                .setPositiveButton("Add", (dialog, which) -> pin(manager, folderIds, label))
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
            Intent confirmed = new Intent(this, FolderShortcutPinnedReceiver.class)
                    .setAction(FolderShortcutPinnedReceiver.PINNED)
                    .setData(Uri.parse("pooldrive-pin://result/" + key))
                    .putExtra("label", label);
            PendingIntent callback = PendingIntent.getBroadcast(this, 0, confirmed,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (!manager.requestPinShortcut(shortcut, callback.getIntentSender())) {
                message("Could not request a Home screen shortcut. Copy the folder link instead.");
                return;
            }
            // The launcher handles the final confirmation; the receiver shows a
            // success message only if Android actually pins this shortcut.
            finish();
        } catch (Exception e) {
            android.util.Log.e("PoolDriveShortcut", "Could not request pinned shortcut", e);
            message("Could not request a Home screen shortcut. Try a supported launcher or use the folder link.");
        }
    }

    private void message(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        finish();
    }
}
