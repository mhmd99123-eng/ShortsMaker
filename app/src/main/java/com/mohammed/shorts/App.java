package com.mohammed.shorts;

import android.app.Application;

public final class App extends Application {
  @Override
  public void onCreate() {
    super.onCreate();
    ErrorLog.init(this);
  }
}
