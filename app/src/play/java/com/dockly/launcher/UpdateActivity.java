package com.dockly.launcher;

import android.app.Activity;
import android.os.Bundle;

/** Sabor «play»: sin autoactualización (Google Play no la permite). */
public class UpdateActivity extends Activity {
    @Override protected void onCreate(Bundle b) { super.onCreate(b); finish(); }
}
