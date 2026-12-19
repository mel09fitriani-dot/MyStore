package id.mystore.retail;

import android.content.Intent;
import android.os.Build;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import com.getcapacitor.*;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "LocalStoreBridge")
public class LocalStoreBridgePlugin extends Plugin {
  private NsdManager.DiscoveryListener activeDiscovery;
  private WifiManager.MulticastLock multicastLock;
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

  @PluginMethod public void discoverOwner(PluginCall call) {
    NsdManager manager = (NsdManager)getContext().getSystemService(getContext().NSD_SERVICE);
    if (manager == null) { call.reject("Layanan penemuan Wi-Fi tidak tersedia."); return; }
    final Handler handler = new Handler(Looper.getMainLooper());
    final boolean[] finished = {false};
    WifiManager wifi = (WifiManager)getContext().getApplicationContext().getSystemService(getContext().WIFI_SERVICE);
    try {
      if (wifi != null) {
        multicastLock = wifi.createMulticastLock("MyStore-NSD");
        multicastLock.setReferenceCounted(false);
        multicastLock.acquire();
      }
    } catch (Exception e) { android.util.Log.w("MyStoreLAN", "Multicast lock unavailable", e); }
    final Runnable releaseMulticast = () -> {
      try { if (multicastLock != null && multicastLock.isHeld()) multicastLock.release(); }
      catch (Exception ignored) {}
      multicastLock = null;
    };
    final NsdManager.DiscoveryListener[] holder = new NsdManager.DiscoveryListener[1];
    Runnable timeout = () -> {
      if (finished[0]) return;
      finished[0] = true;
      try { manager.stopServiceDiscovery(holder[0]); } catch (Exception ignored) {}
      releaseMulticast.run();
      call.reject("HP Owner belum ditemukan di Wi-Fi toko.");
    };
    holder[0] = new NsdManager.DiscoveryListener() {
      @Override public void onDiscoveryStarted(String type) {}
      @Override public void onServiceFound(NsdServiceInfo service) {
        if (!"_mystore._tcp.".equals(service.getServiceType()) || !"MyStore-Owner".equals(service.getServiceName()) || finished[0]) return;
        manager.resolveService(service, new NsdManager.ResolveListener() {
          @Override public void onResolveFailed(NsdServiceInfo info, int error) {}
          @Override public void onServiceResolved(NsdServiceInfo info) {
            if (finished[0]) return;
            finished[0] = true;
            handler.removeCallbacks(timeout);
            releaseMulticast.run();
            try { manager.stopServiceDiscovery(holder[0]); } catch (Exception ignored) {}
            JSObject result = new JSObject();
            result.put("host", info.getHost().getHostAddress());
            result.put("port", info.getPort());
            result.put("service", info.getServiceName());
            call.resolve(result);
          }
        });
      }
      @Override public void onServiceLost(NsdServiceInfo service) {}
      @Override public void onDiscoveryStopped(String type) {}
      @Override public void onStartDiscoveryFailed(String type, int error) {
        if (!finished[0]) { finished[0] = true; handler.removeCallbacks(timeout); releaseMulticast.run(); call.reject("Gagal mencari HP Owner di Wi-Fi. Kode: " + error); }
      }
      @Override public void onStopDiscoveryFailed(String type, int error) {}
    };
    activeDiscovery = holder[0];
    try {
      manager.discoverServices("_mystore._tcp.", NsdManager.PROTOCOL_DNS_SD, holder[0]);
      handler.postDelayed(timeout, 12000);
    } catch (Exception e) { handler.removeCallbacks(timeout); finished[0] = true; releaseMulticast.run(); call.reject("Penemuan Owner gagal: " + e.getMessage(), e); }
  }

  @PluginMethod public void stopOwnerService(PluginCall call) {
    Intent intent = new Intent(getContext(), LocalStoreForegroundService.class);
    intent.setAction(LocalStoreForegroundService.ACTION_STOP);
    getContext().startService(intent);
    call.resolve();
  }
}