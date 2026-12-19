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
  private NsdManager activeManager;
  private Handler activeHandler;
  private Runnable activeTimeout;
  private WifiManager.MulticastLock multicastLock;
  private PluginCall activeCall;
  private boolean discoveryFinished = true;

  private synchronized void cleanupDiscovery(boolean rejectCall, String message) {
    if (discoveryFinished) return;
    discoveryFinished = true;
    if (activeHandler != null && activeTimeout != null) activeHandler.removeCallbacks(activeTimeout);
    try { if (activeManager != null && activeDiscovery != null) activeManager.stopServiceDiscovery(activeDiscovery); }
    catch (Exception ignored) {}
    try { if (multicastLock != null && multicastLock.isHeld()) multicastLock.release(); }
    catch (Exception ignored) {}
    multicastLock = null;
    activeDiscovery = null;
    activeManager = null;
    activeHandler = null;
    activeTimeout = null;
    PluginCall pending = activeCall;
    activeCall = null;
    if (rejectCall && pending != null) pending.reject(message);
  }

  @Override public void handleOnDestroy() {
    cleanupDiscovery(true, "Penemuan Owner dihentikan karena aplikasi ditutup.");
    super.handleOnDestroy();
  }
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
    cleanupDiscovery(true, "Penemuan sebelumnya digantikan pencarian baru.");
    final Handler handler = new Handler(Looper.getMainLooper());
    final boolean[] finished = {false};
    synchronized (this) {
      discoveryFinished = false;
      activeManager = manager;
      activeHandler = handler;
      activeCall = call;
    }
    WifiManager wifi = (WifiManager)getContext().getApplicationContext().getSystemService(getContext().WIFI_SERVICE);
    try {
      if (wifi != null) {
        multicastLock = wifi.createMulticastLock("MyStore-NSD");
        multicastLock.setReferenceCounted(false);
        multicastLock.acquire();
      }
    } catch (Exception e) { android.util.Log.w("MyStoreLAN", "Multicast lock unavailable", e); }
    final WifiManager.MulticastLock requestLock = multicastLock;
    final Runnable releaseMulticast = () -> {
      try { if (requestLock != null && requestLock.isHeld()) requestLock.release(); }
      catch (Exception ignored) {}
      synchronized (this) { if (multicastLock == requestLock) multicastLock = null; }
    };
    final NsdManager.DiscoveryListener[] holder = new NsdManager.DiscoveryListener[1];
    Runnable timeout = () -> {
      if (finished[0]) return;
      finished[0] = true;
      releaseMulticast.run();
      synchronized (this) {
        discoveryFinished = true;
        activeDiscovery = null; activeManager = null; activeHandler = null; activeTimeout = null; activeCall = null;
      }
      try { manager.stopServiceDiscovery(holder[0]); } catch (Exception ignored) {}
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
            synchronized (this) {
              discoveryFinished = true;
              activeDiscovery = null; activeManager = null; activeHandler = null; activeTimeout = null; activeCall = null;
            }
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
        if (!finished[0]) {
          finished[0] = true; handler.removeCallbacks(timeout); releaseMulticast.run();
          synchronized (this) {
            discoveryFinished = true;
            activeDiscovery = null; activeManager = null; activeHandler = null; activeTimeout = null; activeCall = null;
          }
          call.reject("Gagal mencari HP Owner di Wi-Fi. Kode: " + error);
        }
      }
      @Override public void onStopDiscoveryFailed(String type, int error) {}
    };
    synchronized (this) { activeDiscovery = holder[0]; activeTimeout = timeout; }
    try {
      manager.discoverServices("_mystore._tcp.", NsdManager.PROTOCOL_DNS_SD, holder[0]);
      handler.postDelayed(timeout, 12000);
    } catch (Exception e) {
      handler.removeCallbacks(timeout); finished[0] = true; releaseMulticast.run();
      synchronized (this) {
        discoveryFinished = true;
        activeDiscovery = null; activeManager = null; activeHandler = null; activeTimeout = null; activeCall = null;
      }
      call.reject("Penemuan Owner gagal: " + e.getMessage(), e);
    }
  }

  @PluginMethod public void checkOwnerHealth(PluginCall call) {
    String host = call.getString("host", "");
    int port = call.getInt("port", 18765);
    if (host.isEmpty() || port < 1 || port > 65535) {
      call.reject("Alamat Owner tidak valid.");
      return;
    }
    new Thread(() -> {
      java.net.HttpURLConnection connection = null;
      try {
        java.net.URL url = new java.net.URL("http://" + host + ":" + port + "/health");
        connection = (java.net.HttpURLConnection)url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(3500);
        connection.setReadTimeout(3500);
        connection.setUseCaches(false);
        int status = connection.getResponseCode();
        if (status != 200) throw new java.io.IOException("HTTP " + status);
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream input = connection.getInputStream()) {
          byte[] buffer = new byte[1024]; int count;
          while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        JSObject health = new JSObject(output.toString("UTF-8"));
        if (!"mystore-lan".equals(health.getString("service")) || !"ready".equals(health.getString("status"))) {
          throw new java.io.IOException("Layanan Owner belum siap.");
        }
        JSObject result = new JSObject();
        result.put("reachable", true);
        result.put("host", host);
        result.put("port", port);
        result.put("stage", health.getString("stage"));
        call.resolve(result);
      } catch (Exception e) {
        call.reject("HP Owner ditemukan, tetapi layanan LAN tidak merespons: " + e.getMessage(), e);
      } finally {
        if (connection != null) connection.disconnect();
      }
    }, "MyStore-Owner-health").start();
  }

  @PluginMethod public void pairEmployee(PluginCall call) {
    String host = call.getString("host", "");
    int port = call.getInt("port", 18765);
    String accessToken = call.getString("accessToken", "");
    if (host.isEmpty() || accessToken.isEmpty() || port < 1 || port > 65535) {
      call.reject("Informasi pairing karyawan tidak lengkap.");
      return;
    }
    new Thread(() -> {
      java.net.HttpURLConnection connection = null;
      try {
        java.net.URL url = new java.net.URL("http://" + host + ":" + port + "/pair");
        connection = (java.net.HttpURLConnection)url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(10000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setRequestProperty("Authorization", "Bearer " + accessToken);
        byte[] body = new org.json.JSONObject().put("access_token", accessToken).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(body.length);
        try (java.io.OutputStream output = connection.getOutputStream()) { output.write(body); }
        int status = connection.getResponseCode();
        java.io.InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        if (stream != null) try (java.io.InputStream input = stream) {
          byte[] buffer = new byte[2048]; int count;
          while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        String response = output.toString("UTF-8");
        if (status != 200) throw new java.io.IOException("HTTP " + status + ": " + response);
        JSObject result = new JSObject(response);
        call.resolve(result);
      } catch (Exception e) {
        call.reject("Pairing ke Owner gagal: " + e.getMessage(), e);
      } finally {
        if (connection != null) connection.disconnect();
      }
    }, "MyStore-employee-pairing").start();
  }

  private String asciiJson(String value) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      if (ch > 0x7e) out.append((char)92).append('u').append(String.format(java.util.Locale.ROOT, "%04x", (int)ch));
      else out.append(ch);
    }
    return out.toString();
  }

  @PluginMethod public void submitOwnerTransaction(PluginCall call) {
    String host = call.getString("host", "");
    int port = call.getInt("port", 18765);
    String deviceToken = call.getString("deviceToken", "");
    JSObject transaction = call.getObject("transaction");
    if (host.isEmpty() || deviceToken.isEmpty() || transaction == null) {
      call.reject("Data transaksi atau koneksi Owner tidak lengkap.");
      return;
    }
    new Thread(() -> {
      java.net.HttpURLConnection connection = null;
      try {
        java.net.URL url = new java.net.URL("http://" + host + ":" + port + "/transactions");
        connection = (java.net.HttpURLConnection)url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setRequestProperty("Authorization", "Bearer " + deviceToken);
        byte[] body = asciiJson(transaction.toString()).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        if (body.length > 65536) throw new java.io.IOException("Ukuran transaksi terlalu besar.");
        connection.setFixedLengthStreamingMode(body.length);
        try (java.io.OutputStream output = connection.getOutputStream()) { output.write(body); }
        int status = connection.getResponseCode();
        java.io.InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        if (stream != null) try (java.io.InputStream input = stream) {
          byte[] buffer = new byte[2048]; int count;
          while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        String response = output.toString("UTF-8");
        if (status != 200) throw new java.io.IOException("HTTP " + status + ": " + response);
        call.resolve(new JSObject(response));
      } catch (Exception e) {
        call.reject("Transaksi belum diterima Owner: " + e.getMessage(), e);
      } finally {
        if (connection != null) connection.disconnect();
      }
    }, "MyStore-owner-transaction").start();
  }

  @PluginMethod public void saveOwnerCatalog(PluginCall call) {
    String storeId=call.getString("storeId","");
    String branchId=call.getString("branchId","");
    JSArray products=call.getArray("products");
    if(storeId.isEmpty()||branchId.isEmpty()||products==null){call.reject("Katalog Owner atau cabang tidak lengkap.");return;}
    try {
      org.json.JSONArray rows=new org.json.JSONArray(products.toString());
      LocalStoreForegroundService.OwnerLedger.saveCatalog(getContext(),storeId,branchId,rows);
      JSObject result=new JSObject();result.put("saved",rows.length());call.resolve(result);
    } catch(Exception e){call.reject("Gagal menyimpan katalog lokal Owner: "+e.getMessage(),e);}
  }

  @PluginMethod public void getOwnerTransactions(PluginCall call) {
    String storeId=call.getString("storeId","");
    String branchId=call.getString("branchId","");
    if(storeId.isEmpty()||branchId.isEmpty()){call.reject("Store ID atau Branch ID tidak tersedia.");return;}
    try {
      org.json.JSONArray rows=LocalStoreForegroundService.OwnerLedger.readTransactions(getContext(),storeId,branchId);
      JSObject result=new JSObject();result.put("transactions",new JSArray(rows.toString()));call.resolve(result);
    } catch(Exception e){call.reject("Gagal membaca transaksi LAN: "+e.getMessage(),e);}
  }

  @PluginMethod public void fetchOwnerCatalog(PluginCall call) {
    String host=call.getString("host","");int port=call.getInt("port",18765);String token=call.getString("deviceToken","");
    if(host.isEmpty()||token.isEmpty()){call.reject("Koneksi Owner belum lengkap.");return;}
    new Thread(()->{
      java.net.HttpURLConnection connection=null;
      try{
        connection=(java.net.HttpURLConnection)new java.net.URL("http://"+host+":"+port+"/catalog").openConnection();
        connection.setRequestMethod("GET");connection.setConnectTimeout(5000);connection.setReadTimeout(8000);
        connection.setRequestProperty("Authorization","Bearer "+token);connection.setUseCaches(false);
        int status=connection.getResponseCode();
        java.io.InputStream stream=status>=200&&status<300?connection.getInputStream():connection.getErrorStream();
        java.io.ByteArrayOutputStream output=new java.io.ByteArrayOutputStream();
        if(stream!=null)try(java.io.InputStream input=stream){byte[] buffer=new byte[4096];int count;while((count=input.read(buffer))!=-1)output.write(buffer,0,count);}
        String response=output.toString("UTF-8");if(status!=200)throw new java.io.IOException("HTTP "+status+": "+response);
        call.resolve(new JSObject(response));
      }catch(Exception e){call.reject("Gagal mengambil katalog dari Owner: "+e.getMessage(),e);}
      finally{if(connection!=null)connection.disconnect();}
    },"MyStore-fetch-owner-catalog").start();
  }

  @PluginMethod public void stopOwnerService(PluginCall call) {
    Intent intent = new Intent(getContext(), LocalStoreForegroundService.class);
    intent.setAction(LocalStoreForegroundService.ACTION_STOP);
    getContext().startService(intent);
    call.resolve();
  }

  @PluginMethod public void saveExportFile(PluginCall call) {
    String filename=call.getString("filename","");
    String mimeType=call.getString("mimeType","application/octet-stream");
    String encoded=call.getString("base64","");
    if(filename.isEmpty()||encoded.isEmpty()){call.reject("File ekspor kosong atau nama file tidak valid.");return;}
    try {
      byte[] bytes=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT);
      android.net.Uri uri;
      if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q){
        android.content.ContentValues values=new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,filename);
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,mimeType);
        values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS+"/MyStore");
        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
        uri=getContext().getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new java.io.IOException("Tidak dapat membuat file di folder Download.");
        try(java.io.OutputStream output=getContext().getContentResolver().openOutputStream(uri)){
          if(output==null)throw new java.io.IOException("Tidak dapat menulis file.");
          output.write(bytes);output.flush();
        }
        android.content.ContentValues done=new android.content.ContentValues();
        done.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);
        getContext().getContentResolver().update(uri,done,null,null);
      } else {
        java.io.File dir=getContext().getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
        if(dir==null)throw new java.io.IOException("Folder Download tidak tersedia.");
        if(!dir.exists()&&!dir.mkdirs())throw new java.io.IOException("Gagal membuat folder Download.");
        java.io.File file=new java.io.File(dir,filename);
        try(java.io.FileOutputStream output=new java.io.FileOutputStream(file)){output.write(bytes);output.flush();}
        uri=android.net.Uri.fromFile(file);
      }
      JSObject result=new JSObject();result.put("saved",true);result.put("uri",uri.toString());result.put("filename",filename);
      call.resolve(result);
    } catch(Exception e){call.reject("Gagal menyimpan file: "+e.getMessage(),e);}
  }
}
