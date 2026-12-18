package com.tataplay.dth;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final String DEFAULT_INPUT_ID = "com.droidlogic.tvinput/.services.Hdmi3InputService/HW7";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        launchDth();
        finish();
    }

    private void launchDth() {
        String targetInput = DEFAULT_INPUT_ID;
        try {
            TvInputManager tim = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
            if (tim != null) {
                for (TvInputInfo info : tim.getTvInputList()) {
                    String id = info.getId();
                    if (id != null && (id.contains("HDMI300003") || id.contains("MSTAR"))) {
                        targetInput = id;
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        Uri uri = TvContract.buildChannelUriForPassthroughInput(targetInput);
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.setDataAndType(uri, "vnd.android.cursor.item/channel");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        try {
            startActivity(intent);
        } catch (Exception e) {
            try {
                Uri fallbackUri = TvContract.buildChannelUriForPassthroughInput(DEFAULT_INPUT_ID);
                Intent fbIntent = new Intent(Intent.ACTION_VIEW, fallbackUri);
                fbIntent.setDataAndType(fallbackUri, "vnd.android.cursor.item/channel");
                fbIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(fbIntent);
            } catch (Exception ex) {
                Toast.makeText(this, "Could not open HDMI 3 (Tata Play)", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
