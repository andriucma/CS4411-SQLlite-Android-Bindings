package com.cs4411.medialist;

import android.app.Activity;
import android.os.Bundle;

public final class AddMediaActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_media);

        findViewById(R.id.cancel).setOnClickListener(view -> finish());
    }
}
