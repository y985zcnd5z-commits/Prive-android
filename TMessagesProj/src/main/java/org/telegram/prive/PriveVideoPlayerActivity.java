package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.widget.VideoView;

import org.telegram.messenger.R;

import static org.telegram.messenger.AndroidUtilities.dp;

/** PRIVE t3161: full-screen in-app player for an unlocked (paid) video (iPhone: AVPlayerViewController). The signed URL is never stored. */
public class PriveVideoPlayerActivity extends Activity {
    public static void open(Context ctx, String url) {
        Intent i = new Intent(ctx, PriveVideoPlayerActivity.class);
        i.putExtra("url", url);
        if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String url = getIntent().getStringExtra("url");
        if (url == null) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        VideoView v = new VideoView(this);
        v.setContentDescription("Full video");
        root.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        ProgressBar pb = new ProgressBar(this);
        root.addView(pb, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_layer_close);
        close.setColorFilter(Color.WHITE);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setContentDescription("Close");
        close.setOnClickListener(x -> finish());
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.START);
        clp.topMargin = dp(28);
        root.addView(close, clp);
        setContentView(root);
        MediaController mc = new MediaController(this);
        mc.setAnchorView(v);
        v.setMediaController(mc);
        v.setOnPreparedListener(mp -> { pb.setVisibility(View.GONE); PriveDebugLog.log("locked: full video player shown"); v.start(); });
        v.setOnErrorListener((mp, w, e) -> { pb.setVisibility(View.GONE); Toast.makeText(this, "Couldn\u2019t play this video. Try again.", Toast.LENGTH_SHORT).show(); finish(); return true; });
        v.setVideoURI(Uri.parse(url));
    }
}
