package br.com.gestaoculturalpro.gcpconverter;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

public final class UpdateResultActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent result = getIntent();
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = Build.VERSION.SDK_INT >= 33
                    ? result.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation != null) {
                try { startActivity(confirmation); }
                catch (ActivityNotFoundException error) { inform("O instalador do Android está indisponível."); }
            }
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            inform("O Android não concluiu a atualização.");
        }
        finish();
    }

    private void inform(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
