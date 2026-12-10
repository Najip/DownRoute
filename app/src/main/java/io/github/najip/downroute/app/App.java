package io.github.najip.downroute.app;

import android.app.Application;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Backend.init(this);
    }
}
