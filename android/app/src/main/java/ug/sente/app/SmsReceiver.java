package ug.sente.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.LinkedHashMap;
import java.util.Map;

/** Catches each incoming SMS. Money messages (they mention UGX) are queued for Sente; everything else is left alone. */
public class SmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (parts == null) return;
        // A long message arrives in pieces: join the pieces from the same sender.
        Map<String, StringBuilder> bodies = new LinkedHashMap<>();
        Map<String, Long> times = new LinkedHashMap<>();
        for (SmsMessage m : parts) {
            if (m == null) continue;
            String from = String.valueOf(m.getOriginatingAddress());
            StringBuilder b = bodies.get(from);
            if (b == null) { b = new StringBuilder(); bodies.put(from, b); times.put(from, m.getTimestampMillis()); }
            b.append(m.getMessageBody());
        }
        boolean any = false;
        for (Map.Entry<String, StringBuilder> e : bodies.entrySet()) {
            String body = e.getValue().toString();
            if (!SmsStore.isMoney(body)) continue;
            Long t = times.get(e.getKey());
            SmsStore.add(ctx, body, t == null || t <= 0 ? System.currentTimeMillis() : t);
            any = true;
        }
        if (any) MainActivity.tellPage();
    }
}
