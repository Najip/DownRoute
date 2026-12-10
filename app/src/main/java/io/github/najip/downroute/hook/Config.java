package io.github.najip.downroute.hook;

import io.github.najip.downroute.core.Settings;

/** Source of the current settings inside a hooked process. Must be cheap: it is read per download. */
public interface Config {
    Settings get();
}
