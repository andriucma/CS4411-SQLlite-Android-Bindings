package com.cs4411.medialist;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        findViewById(R.id.add_media).setOnClickListener(view ->
                startActivity(new Intent(this, AddMediaActivity.class)));
    }
}
