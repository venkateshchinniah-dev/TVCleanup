package com.airteldigitaltv.dth;

import android.app.Activity;
import android.content.Intent;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.List;

/**
 * Tiny launcher shortcut that switches the TV directly to Airtel Digital TV on HDMI 3.
 */
public class MainActivity extends Activity {

    private static final String DEFAULT_INPUT_ID =
        "com.droidlogic.tvinput/.services.Hdmi3InputService/HW7";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String inputId = resolveHdmi3InputId();
        boolean launched = false;
        if (inputId != null) {
            try {
                Uri uri = TvContract.buildChannelUriForPassthroughInput(inputId);
                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                intent.setDataAndType(uri, "vnd.android.cursor.item/channel");
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                launched = true;
            } catch (Exception ignored) {
                launched = false;
            }
        }
        if (!launched) {
            Toast.makeText(this, "Could not open HDMI 3 (Airtel Digital TV)", Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private String resolveHdmi3InputId() {
        try {
            TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
            if (tim != null) {
                List<TvInputInfo> list = tim.getTvInputList();
                if (list != null) {
                    for (TvInputInfo info : list) {
                        if (DEFAULT_INPUT_ID.equals(info.getId())) {
                            return info.getId();
                        }
                    }
                    for (TvInputInfo info : list) {
                        String id = info.getId();
                        if (id != null && (id.contains("Hdmi3") || id.contains("HDMI3"))) {
                            return id;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall through to default input ID
        }
        return DEFAULT_INPUT_ID;
    }
}
