package com.vitra.music;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(YTMusicPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
