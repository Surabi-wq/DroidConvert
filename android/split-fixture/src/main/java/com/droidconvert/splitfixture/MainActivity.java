package com.droidconvert.splitfixture;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText(getString(R.string.fixture_text));
        view.setTextSize(22f);
        setContentView(view);
    }
}
