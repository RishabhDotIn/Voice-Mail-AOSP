package com.poco.livevoicemail;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class DialerFormatters {
    public interface PhotoCallback {
        void onPhotoLoaded(Bitmap circularBitmap);
    }

    public static final class SimAccount {
        public final PhoneAccountHandle handle;
        public final int slotIndex;
        public final String carrierName;
        public final String shortLabel;

        public SimAccount(PhoneAccountHandle handle, int slotIndex, String carrierName) {
            this.handle = handle;
            this.slotIndex = slotIndex;
            this.carrierName = carrierName != null ? carrierName.trim() : "";
            String slot = "SIM " + (slotIndex + 1);
            this.shortLabel = this.carrierName.isEmpty() ? slot : (slot + " · " + this.carrierName);
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> PHOTO_CACHE = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value != null ? value.getByteCount() : 0;
        }
    };
    private static final Map<String, String> SIM_LABEL_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> PHOTO_URI_CACHE = new ConcurrentHashMap<>();
    private static final String MISSING_URI = "__NONE__";

    private DialerFormatters() {}

    public static String digitsOnly(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String formatPhoneDisplay(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim();
        if (t.isEmpty() || t.indexOf('*') >= 0 || t.indexOf('#') >= 0) {
            return t;
        }
        boolean hasPlus = t.startsWith("+");
        String d = digitsOnly(t);
        if (d.isEmpty()) {
            return t;
        }
        // Indian +91 / 91 numbers (supports partial keypad typing 3..12 digits and full 12 digits)
        if ((hasPlus && d.startsWith("91") && d.length() >= 3 && d.length() <= 12)
                || (!hasPlus && d.startsWith("91") && d.length() == 12)) {
            String rest = d.substring(2);
            return rest.length() > 5
                    ? "+91 " + rest.substring(0, 5) + " " + rest.substring(5)
                    : "+91 " + rest;
        }
        // 0-prefixed 11-digit Indian mobile numbers (e.g., 09876543210)
        if (!hasPlus && d.startsWith("0") && d.length() == 11 && d.charAt(1) >= '6') {
            return "0" + d.substring(1, 6) + " " + d.substring(6);
        }
        // Domestic 10-digit mobile numbers or partial typing (6..10 digits starting with 6-9)
        if (!hasPlus && d.length() >= 6 && d.length() <= 10 && d.charAt(0) >= '6') {
            return d.substring(0, 5) + " " + d.substring(5);
        }
        // US/Canada +1 10 digits
        if ((hasPlus && d.startsWith("1") && d.length() == 11)
                || (!hasPlus && d.startsWith("1") && d.length() == 11)) {
            return "+1 (" + d.substring(1, 4) + ") " + d.substring(4, 7) + "-" + d.substring(7);
        }
        return t;
    }

    public static String toT9Digits(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c >= 'a' && c <= 'c') {
                sb.append('2');
            } else if (c >= 'd' && c <= 'f') {
                sb.append('3');
            } else if (c >= 'g' && c <= 'i') {
                sb.append('4');
            } else if (c >= 'j' && c <= 'l') {
                sb.append('5');
            } else if (c >= 'm' && c <= 'o') {
                sb.append('6');
            } else if (c >= 'p' && c <= 's') {
                sb.append('7');
            } else if (c >= 't' && c <= 'v') {
                sb.append('8');
            } else if (c >= 'w' && c <= 'z') {
                sb.append('9');
            }
        }
        return sb.toString();
    }

    public static List<SimAccount> getActiveSims(Context context) {
        List<SimAccount> result = new ArrayList<>();
        if (context == null || context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            return result;
        }
        TelecomManager tm = context.getSystemService(TelecomManager.class);
        if (tm == null) {
            return result;
        }
        List<PhoneAccountHandle> handles;
        try {
            handles = tm.getCallCapablePhoneAccounts();
        } catch (Throwable t) {
            return result;
        }
        if (handles == null || handles.isEmpty()) {
            return result;
        }

        List<SubscriptionInfo> subs = null;
        try {
            SubscriptionManager sm = context.getSystemService(SubscriptionManager.class);
            if (sm != null) {
                subs = sm.getActiveSubscriptionInfoList();
            }
        } catch (Throwable ignored) {
        }

        for (int i = 0; i < handles.size(); i++) {
            PhoneAccountHandle h = handles.get(i);
            String id = h.getId() != null ? h.getId() : "";
            int slot = i;
            String carrier = "";
            try {
                PhoneAccount pa = tm.getPhoneAccount(h);
                if (pa != null && pa.getLabel() != null) {
                    carrier = pa.getLabel().toString().trim();
                }
            } catch (Throwable ignored) {
            }
            if (subs != null) {
                for (SubscriptionInfo si : subs) {
                    String subIdStr = String.valueOf(si.getSubscriptionId());
                    String iccId = si.getIccId() != null ? si.getIccId() : "";
                    boolean matches = id.equals(subIdStr)
                            || (!iccId.isEmpty() && id.contains(iccId))
                            || (!carrier.isEmpty() && si.getDisplayName() != null
                            && carrier.equalsIgnoreCase(si.getDisplayName().toString().trim()));
                    if (matches) {
                        slot = Math.max(0, si.getSimSlotIndex());
                        if (carrier.isEmpty() && si.getDisplayName() != null) {
                            carrier = si.getDisplayName().toString().trim();
                        }
                        break;
                    }
                }
            }
            SimAccount sim = new SimAccount(h, slot, carrier);
            result.add(sim);
            if (!id.isEmpty()) {
                SIM_LABEL_CACHE.put(id, sim.shortLabel);
            }
        }
        return result;
    }

    public static void warmSimCache(Context context) {
        getActiveSims(context);
    }

    public static String resolveSimLabel(Context context, String phoneAccountId) {
        if (phoneAccountId == null || phoneAccountId.trim().isEmpty()) {
            return "";
        }
        String key = phoneAccountId.trim();
        String cached = SIM_LABEL_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        List<SimAccount> sims = getActiveSims(context);
        cached = SIM_LABEL_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        for (SimAccount sim : sims) {
            String hId = sim.handle.getId();
            if (hId != null && (hId.contains(key) || key.contains(hId))) {
                SIM_LABEL_CACHE.put(key, sim.shortLabel);
                return sim.shortLabel;
            }
        }
        return "";
    }

    public static void placeCall(Activity activity, String rawNumber) {
        placeCall(activity, rawNumber, null);
    }

    public static void placeCall(Activity activity, String rawNumber, PhoneAccountHandle preferredHandle) {
        if (activity == null) {
            return;
        }
        String trimmed = rawNumber == null ? "" : rawNumber.trim();
        if (trimmed.isEmpty()) {
            Toast.makeText(activity, "Enter a phone number", Toast.LENGTH_SHORT).show();
            return;
        }
        if (activity.checkSelfPermission(Manifest.permission.CALL_PHONE)
                != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(activity, "Grant Phone permission in Settings", Toast.LENGTH_SHORT).show();
            return;
        }
        if (preferredHandle != null) {
            dispatchCall(activity, trimmed, preferredHandle);
            return;
        }
        List<SimAccount> sims = getActiveSims(activity);
        if (sims.size() >= 2) {
            String[] labels = new String[sims.size()];
            for (int i = 0; i < sims.size(); i++) {
                labels[i] = sims.get(i).shortLabel;
            }
            LiquidGlassDialog.showChoices(
                    activity,
                    "Call " + formatPhoneDisplay(trimmed),
                    "Choose SIM line",
                    labels,
                    which -> dispatchCall(activity, trimmed, sims.get(which).handle),
                    "Cancel");
            return;
        }
        PhoneAccountHandle onlyHandle = sims.size() == 1 ? sims.get(0).handle : null;
        dispatchCall(activity, trimmed, onlyHandle);
    }

    public static void shareAudioEntry(Context context, VoicemailStore.VoicemailEntry entry) {
        if (context == null || entry == null) {
            return;
        }
        String kind = entry.isCallRecording ? "Call Recording" : "Voicemail";
        String who = (entry.callerName != null && !entry.callerName.trim().isEmpty())
                ? entry.callerName.trim()
                : (!entry.number.isEmpty() ? formatPhoneDisplay(entry.number) : "Unknown Caller");
        StringBuilder text = new StringBuilder(kind)
                .append(" · ").append(who)
                .append(" (").append(entry.formattedDuration()).append(')');
        if (entry.transcript != null && !entry.transcript.trim().isEmpty()) {
            text.append("\n\n").append(entry.transcript.trim());
        }

        boolean hasAudio = entry.wavFile != null && entry.wavFile.exists() && entry.wavFile.length() > 44L;
        if (!hasAudio && (entry.transcript == null || entry.transcript.trim().isEmpty())) {
            Toast.makeText(context, "Audio file unavailable to share", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            if (hasAudio) {
                Uri uri = ApkFileProvider.getUriForAudioFile(entry.wavFile, entry.isCallRecording);
                send.setType("audio/wav");
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.setClipData(android.content.ClipData.newRawUri(kind + " - " + who, uri));
                send.putExtra(Intent.EXTRA_SUBJECT, kind + " - " + who);
                send.putExtra(Intent.EXTRA_TEXT, text.toString());
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_SUBJECT, kind + " - " + who);
                send.putExtra(Intent.EXTRA_TEXT, text.toString());
            }
            Intent chooser = Intent.createChooser(send, "Share " + kind);
            if (!(context instanceof Activity)) {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(chooser);
        } catch (Exception e) {
            Toast.makeText(context, "No app available to share", Toast.LENGTH_SHORT).show();
        }
    }

    public static void evictContactPhotoCache(String number) {
        if (number != null && !number.isEmpty()) {
            String key = LiveVoicemailApp.normalizeNumberKey(number);
            if (!key.isEmpty()) {
                PHOTO_URI_CACHE.remove(key);
            }
        } else {
            PHOTO_URI_CACHE.clear();
        }
        PHOTO_CACHE.evictAll();
    }

    /**
     * Prompts the user to confirm and deletes a contact record using its Lookup URI (with a
     * RawContacts fallback), handling runtime permission prompts via {@code onNeedPermission}.
     */
    public static void confirmAndDeleteContact(Activity activity,
                                               long contactId,
                                               String lookupKey,
                                               String displayName,
                                               String phoneNumber,
                                               Runnable onNeedPermission,
                                               Runnable onDeleted) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (activity.checkSelfPermission(Manifest.permission.WRITE_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            if (onNeedPermission != null) {
                onNeedPermission.run();
            } else {
                Toast.makeText(activity, "Grant Contacts permission in Settings", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        String cleanLookup = lookupKey != null ? lookupKey.trim() : "";
        if (contactId <= 0 && cleanLookup.isEmpty()) {
            Toast.makeText(activity, "Contact record not found", Toast.LENGTH_SHORT).show();
            return;
        }
        String label = (displayName != null && !displayName.trim().isEmpty())
                ? displayName.trim() : "this contact";
        LiquidGlassDialog.showConfirm(
                activity,
                "Delete Contact",
                "Delete " + label + " from Contacts? Call history and voicemails remain untouched.",
                "Delete",
                true,
                () -> {
                    final Context appCtx = activity.getApplicationContext();
                    LiveVoicemailApp.ioExecutor().execute(() -> {
                        int deleted = 0;
                        if (contactId > 0 && !cleanLookup.isEmpty()) {
                            try {
                                Uri lookupUri = ContactsContract.Contacts.getLookupUri(contactId, cleanLookup);
                                if (lookupUri != null) {
                                    deleted = appCtx.getContentResolver().delete(lookupUri, null, null);
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        if (deleted <= 0 && contactId > 0) {
                            try {
                                deleted = appCtx.getContentResolver().delete(
                                        ContactsContract.RawContacts.CONTENT_URI,
                                        ContactsContract.RawContacts.CONTACT_ID + "=?",
                                        new String[]{String.valueOf(contactId)});
                            } catch (Exception ignored) {
                            }
                        }
                        evictContactPhotoCache(phoneNumber);
                        final boolean ok = deleted > 0;
                        MAIN.post(() -> {
                            if (ok) {
                                Toast.makeText(appCtx, "Contact deleted", Toast.LENGTH_SHORT).show();
                                if (onDeleted != null && !activity.isFinishing() && !activity.isDestroyed()) {
                                    onDeleted.run();
                                }
                            } else {
                                Toast.makeText(appCtx, "Could not delete contact", Toast.LENGTH_SHORT).show();
                            }
                        });
                    });
                },
                "Cancel");
    }

    /**
     * Updates {@link ContactsContract.Contacts#STARRED} for an existing contact record.
     */
    public static void setContactStarred(Activity activity,
                                         long contactId,
                                         String lookupKey,
                                         String displayName,
                                         boolean starred,
                                         Runnable onNeedPermission,
                                         Runnable onUpdated) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (activity.checkSelfPermission(Manifest.permission.WRITE_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            if (onNeedPermission != null) {
                onNeedPermission.run();
            } else {
                Toast.makeText(activity, "Grant Contacts permission in Settings", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        String cleanLookup = lookupKey != null ? lookupKey.trim() : "";
        if (contactId <= 0 && cleanLookup.isEmpty()) {
            Toast.makeText(activity, "Save contact first to favorite", Toast.LENGTH_SHORT).show();
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            int updated = 0;
            try {
                ContentValues cv = new ContentValues();
                cv.put(ContactsContract.Contacts.STARRED, starred ? 1 : 0);
                if (contactId > 0 && !cleanLookup.isEmpty()) {
                    Uri lookupUri = ContactsContract.Contacts.getLookupUri(contactId, cleanLookup);
                    if (lookupUri != null) {
                        updated = appCtx.getContentResolver().update(lookupUri, cv, null, null);
                    }
                }
                if (updated <= 0 && contactId > 0) {
                    updated = appCtx.getContentResolver().update(
                            ContactsContract.Contacts.CONTENT_URI,
                            cv,
                            ContactsContract.Contacts._ID + "=?",
                            new String[]{String.valueOf(contactId)});
                }
            } catch (Exception ignored) {
            }
            final boolean ok = updated > 0;
            final String who = (displayName != null && !displayName.trim().isEmpty())
                    ? displayName.trim() : "Contact";
            MAIN.post(() -> {
                if (ok) {
                    Toast.makeText(appCtx,
                            starred ? ("★ Added " + who + " to Favorites") : ("Removed " + who + " from Favorites"),
                            Toast.LENGTH_SHORT).show();
                    if (onUpdated != null && !activity.isFinishing() && !activity.isDestroyed()) {
                        onUpdated.run();
                    }
                } else {
                    Toast.makeText(appCtx, "Could not update favorite", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private static void dispatchCall(Activity activity, String number, PhoneAccountHandle handle) {
        Uri uri = Uri.fromParts("tel", number, null);
        TelecomManager tm = activity.getSystemService(TelecomManager.class);
        if (tm != null) {
            Bundle extras = new Bundle();
            if (handle != null) {
                extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle);
            }
            tm.placeCall(uri, extras);
        } else {
            activity.startActivity(new Intent(Intent.ACTION_CALL, uri));
        }
    }

    public static String lookupPhotoUri(Context context, String number) {
        if (context == null || number == null || number.trim().isEmpty()) {
            return "";
        }
        String key = LiveVoicemailApp.normalizeNumberKey(number);
        if (!key.isEmpty()) {
            String cached = PHOTO_URI_CACHE.get(key);
            if (cached != null) {
                return MISSING_URI.equals(cached) ? "" : cached;
            }
        }
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return "";
        }
        String found = "";
        Uri lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number.trim()));
        try (Cursor c = context.getContentResolver().query(
                lookup, new String[]{ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String u = c.getString(0);
                if (u != null) {
                    found = u.trim();
                }
            }
        } catch (Exception ignored) {
        }
        if (!key.isEmpty()) {
            PHOTO_URI_CACHE.put(key, found.isEmpty() ? MISSING_URI : found);
        }
        return found;
    }

    public static Bitmap loadCircularBitmapSync(Context context, String photoUri) {
        if (context == null || photoUri == null || photoUri.isEmpty()) {
            return null;
        }
        Bitmap cached = PHOTO_CACHE.get(photoUri);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        try (InputStream is = context.getContentResolver().openInputStream(Uri.parse(photoUri))) {
            if (is == null) {
                return null;
            }
            Bitmap decoded = BitmapFactory.decodeStream(is);
            if (decoded == null) {
                return null;
            }
            Bitmap circular = makeCircularBitmap(decoded);
            if (circular != decoded) {
                decoded.recycle();
            }
            if (circular != null) {
                PHOTO_CACHE.put(photoUri, circular);
            }
            return circular;
        } catch (Exception e) {
            return null;
        }
    }

    public static void bindAvatarView(Context context, String photoUri, String initials,
                                      int fillColor, int textColor, TextView tv, ImageView iv) {
        if (tv == null) {
            return;
        }
        tv.setText(initials);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(fillColor);
        tv.setBackground(circle);
        tv.setTextColor(textColor);

        if (iv == null) {
            tv.setVisibility(View.VISIBLE);
            return;
        }
        iv.setTag(photoUri);
        if (photoUri == null || photoUri.isEmpty()) {
            iv.setImageDrawable(null);
            iv.setVisibility(View.GONE);
            tv.setVisibility(View.VISIBLE);
            return;
        }
        Bitmap cached = PHOTO_CACHE.get(photoUri);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            iv.setVisibility(View.VISIBLE);
            tv.setVisibility(View.GONE);
            return;
        }
        iv.setImageDrawable(null);
        iv.setVisibility(View.GONE);
        tv.setVisibility(View.VISIBLE);

        final Context appCtx = context.getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            Bitmap bmp = loadCircularBitmapSync(appCtx, photoUri);
            if (bmp == null) {
                return;
            }
            MAIN.post(() -> {
                if (photoUri.equals(iv.getTag())) {
                    iv.setImageBitmap(bmp);
                    iv.setVisibility(View.VISIBLE);
                    tv.setVisibility(View.GONE);
                }
            });
        });
    }

    public static int[] extractFrostedPalette(Bitmap bmp, int alpha) {
        if (bmp == null || bmp.isRecycled()) {
            return null;
        }
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 8, 8, true);
        long rSum = 0;
        long gSum = 0;
        long bSum = 0;
        int count = 0;
        for (int y = 1; y < 7; y++) {
            for (int x = 1; x < 7; x++) {
                int p = scaled.getPixel(x, y);
                if (Color.alpha(p) > 60) {
                    rSum += Color.red(p);
                    gSum += Color.green(p);
                    bSum += Color.blue(p);
                    count++;
                }
            }
        }
        if (scaled != bmp) {
            scaled.recycle();
        }
        if (count == 0) {
            return null;
        }
        float[] hsv = new float[3];
        Color.RGBToHSV((int) (rSum / count), (int) (gSum / count), (int) (bSum / count), hsv);
        hsv[1] = Math.min(0.65f, Math.max(0.28f, hsv[1]));
        hsv[2] = 0.24f;
        int top = Color.HSVToColor(alpha, hsv);
        hsv[2] = 0.14f;
        int mid = Color.HSVToColor(Math.min(255, alpha + 20), hsv);
        hsv[2] = 0.08f;
        int bot = Color.HSVToColor(Math.min(255, alpha + 38), hsv);
        return new int[]{top, mid, bot};
    }

    private static Bitmap makeCircularBitmap(Bitmap src) {
        int size = Math.min(src.getWidth(), src.getHeight());
        if (size <= 0) {
            return null;
        }
        int target = Math.min(size, 256);
        Bitmap out = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float radius = target / 2f;
        canvas.drawCircle(radius, radius, radius, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        int left = (src.getWidth() - size) / 2;
        int top = (src.getHeight() - size) / 2;
        canvas.drawBitmap(src, new Rect(left, top, left + size, top + size),
                new Rect(0, 0, target, target), paint);
        return out;
    }
}
