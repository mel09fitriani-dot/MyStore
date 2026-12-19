package id.mystore.retail;

import android.content.Intent;
import android.os.Build;
import com.getcapacitor.*;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "LocalStoreBridge")
public class LocalStoreBridgePlugin extends Plugin {
  @PluginMethod public void startOwnerService(PluginCall call) {
    Intent intent = new Intent(getContext(), LocalStoreForegroundService.class);
    intent.setAction(LocalStoreForegroundService.ACTION_START);
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) getContext().startForegroundService(intent);
      else getContext().startService(intent);
      JSObject result = new JSObject(); result.put("started", true); result.put("port", 18765);
      call.resolve(result);
    } catch (Exception e) { call.reject("Tidak dapat menjalankan layanan LAN: " + e.getMessage(), e); }
  }

  @PluginMethod public void stopOwnerService(PluginCall call) {
    Intent intent = new Intent(getContext(), LocalStoreForegroundService.class);
    intent.setAction(LocalStoreForegroundService.ACTION_STOP);
    getContext().startService(intent);
    call.resolve();
  }
}