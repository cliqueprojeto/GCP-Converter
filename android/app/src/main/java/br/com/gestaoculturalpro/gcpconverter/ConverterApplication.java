package br.com.gestaoculturalpro.gcpconverter;

import android.app.Application;

public final class ConverterApplication extends Application {
    private ConversionSession conversions;

    synchronized ConversionSession conversions() {
        if (conversions == null) conversions = new ConversionSession(this);
        return conversions;
    }
}
