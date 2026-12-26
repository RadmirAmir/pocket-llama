package dev.pocketllama.video;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import dev.pocketllama.voice.VoiceActivity;

/** Sole Play entrance for links. Do not forward URI grants, extras, selectors or navigation flags. */
public final class ShareVideoActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent shared = getIntent();
            if (state != null || !Intent.ACTION_SEND.equals(shared.getAction())
                    || !"text/plain".equals(shared.getType())) return;
            CharSequence text = shared.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text == null || text.length() > 12000) return;
            String link = VideoUrl.parse(text.toString());
            startActivity(new Intent(this, VoiceActivity.class)
                    .setAction(Intent.ACTION_SEND)
                    .putExtra(Intent.EXTRA_TEXT, link));
        } catch (Exception invalid) {
            // Malformed input or unparcelable extras from a sending app never reach the vault.
        } finally {
            finish();
        }
    }
}
