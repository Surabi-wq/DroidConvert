package com.droidconvert.splitfixture.feature;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class FeatureActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText(R.string.feature_text);
        view.setTextSize(22f);
        setContentView(view);
    }
}
