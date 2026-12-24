package dev.pocketllama.test;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.tts.PokkaPlayer;
import org.json.JSONObject;

/** Runs in a disposable, unprivileged, offline test APK on an empty emulator. */
public final class PokkaPlaybackActivity extends Activity {
    private static final String TAG = "PocketAudioTest";
    private final Handler main = new Handler(Looper.getMainLooper());
    private PokkaPlayer player;
    private boolean began, paused, resumed, secondPart;
    private long started;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        GateSession.unlock();
        player = new PokkaPlayer(this,this::event);
    }

    @Override public void onResume() {
        super.onResume();
        if (!began) {
            began=true;
            main.postDelayed(()->send(1,"start"),700);
        }
    }

    private void send(long ticket,String action) {
        try {
            JSONObject args = new JSONObject().put("command",action).put("ticket",ticket);
            if (action.equals("start")) {
                started=SystemClock.elapsedRealtime();
                args.put("voice",ticket==1?"f":"m").put("language","auto")
                    .put("summary",ticket==1).put("text",ticket==1
                        ? "- Сегодня в Москве отличная погода. [#18]\n- The sky is clear. [#19]"
                        : "Проверка остановки воспроизведения. Вторая фраза.");
            }
            if(action.equals("speed"))args.put("speed",1.25);
            player.control(args);
        } catch (Exception failure) {
            Log.e(TAG,"FAIL control "+action+" "+failure.getClass().getSimpleName());
        }
    }

    private void event(long ticket,String state,int part,int total,String error) {
        Log.i(TAG,"session "+ticket+" "+state+" part "+part+"/"+total+
                " after "+(SystemClock.elapsedRealtime()-started)+" ms");
        if (state.equals("failed")) { Log.e(TAG,"FAIL "+error);return; }
        if (ticket==1 && state.equals("playing") && !paused) {
            if (part!=1 || total!=2) {Log.e(TAG,"FAIL expected two clean sentences");return;}
            paused=true;
            main.post(()->send(1,"pause"));
        } else if (ticket==1 && state.equals("paused")) {
            main.postDelayed(()->{send(1,"speed");send(1,"resume");},400);
        } else if (ticket==1 && state.equals("playing")) {
            resumed=true;
            if (part==2) secondPart=true;
        } else if (ticket==1 && state.equals("ended")) {
            if (!resumed || !secondPart) { Log.e(TAG,"FAIL missed resume or second sentence");return; }
            main.post(()->send(2,"start"));
        } else if (ticket==2 && state.equals("playing")) {
            main.post(()->{send(1,"stop");send(2,"stop");});
        } else if (ticket==2 && state.equals("stopped")) {
            main.postDelayed(()->{
                GateSession.lock();
                try {
                    player.control(new JSONObject().put("ticket",3).put("command","start"));
                    Log.e(TAG,"FAIL locked request accepted");
                } catch (SecurityException expected) {
                    Log.i(TAG,"PASS offline Android AudioTrack, pause, speed, resume, drain, cancel, lock");
                } catch (Exception invalid) {Log.e(TAG,"FAIL wrong rejection");}
            },500);
        }
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if(player!=null)player.close();
        super.onDestroy();
    }
}
