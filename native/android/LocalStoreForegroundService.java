package id.mystore.retail;

import android.app.*;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class LocalStoreForegroundService extends Service {
  public static final String ACTION_START = "id.mystore.retail.START_LAN";
  public static final String ACTION_STOP = "id.mystore.retail.STOP_LAN";
  private static final int PORT = 18765;
  private volatile boolean running = false;
  private ServerSocket serverSocket;
  private Thread serverThread;
  private NsdManager nsdManager;
  private NsdManager.RegistrationListener registrationListener;

  @Override public void onCreate() {
    super.onCreate();
    createChannel();
  }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && ACTION_STOP.equals(intent.getAction())) {
      stopServer();
      stopForeground(true);
      stopSelf();
      return START_NOT_STICKY;
    }
    startForeground(18765, notification());
    startServer();
    return START_STICKY;
  }

  private void createChannel() {
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel c = new NotificationChannel("mystore_lan", "MyStore koneksi toko", NotificationManager.IMPORTANCE_LOW);
      c.setDescription("Menjaga layanan transaksi lokal MyStore tetap aktif.");
      ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
    }
  }

  private Notification notification() {
    Notification.Builder b = Build.VERSION.SDK_INT >= 26
      ? new Notification.Builder(this, "mystore_lan") : new Notification.Builder(this);
    return b.setContentTitle("MyStore — koneksi toko aktif")
      .setContentText("Menunggu koneksi perangkat kasir di jaringan Wi-Fi toko")
      .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
      .setOngoing(true).build();
  }

  private synchronized void startServer() {
    if (running) return;
    running = true;
    serverThread = new Thread(() -> {
      try {
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(PORT));
        registerLanService();
        while (running) {
          Socket s = serverSocket.accept();
          new Thread(() -> handle(s), "MyStore-LAN-client").start();
        }
      } catch (IOException e) {
        if (running) android.util.Log.e("MyStoreLAN", "LAN server stopped", e);
      } finally { running = false; }
    }, "MyStore-LAN-server");
    serverThread.start();
  }

  private void registerLanService() {
    try {
      nsdManager = (NsdManager)getSystemService(NSD_SERVICE);
      NsdServiceInfo info = new NsdServiceInfo();
      info.setServiceName("MyStore-Owner");
      info.setServiceType("_mystore._tcp.");
      info.setPort(PORT);
      registrationListener = new NsdManager.RegistrationListener() {
        @Override public void onServiceRegistered(NsdServiceInfo serviceInfo) {
          android.util.Log.i("MyStoreLAN", "Owner service published: " + serviceInfo.getServiceName());
        }
        @Override public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
          android.util.Log.e("MyStoreLAN", "NSD registration failed: " + errorCode);
        }
        @Override public void onServiceUnregistered(NsdServiceInfo serviceInfo) {}
        @Override public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
          android.util.Log.w("MyStoreLAN", "NSD unregistration failed: " + errorCode);
        }
      };
      nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registrationListener);
    } catch (Exception e) { android.util.Log.e("MyStoreLAN", "Cannot publish LAN service", e); }
  }

  private void unregisterLanService() {
    try { if (nsdManager != null && registrationListener != null) nsdManager.unregisterService(registrationListener); }
    catch (Exception ignored) {}
    registrationListener = null;
  }

  private void handle(Socket socket) {
    try (Socket s = socket;
         BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
         OutputStream out = s.getOutputStream()) {
      s.setSoTimeout(5000);
      String requestLine = in.readLine();
      if (requestLine == null || requestLine.length() > 2048) {
        writeResponse(out, 400, "Bad Request", "{\"error\":\"invalid_request\"}");
        return;
      }
      String[] parts = requestLine.split(" ");
      String method = parts.length > 0 ? parts[0] : "";
      String path = parts.length > 1 ? parts[1] : "";
      int headerBytes = 0;
      String line;
      while ((line = in.readLine()) != null && !line.isEmpty()) {
        headerBytes += line.length();
        if (headerBytes > 16384) {
          writeResponse(out, 431, "Request Header Fields Too Large", "{\"error\":\"headers_too_large\"}");
          return;
        }
      }
      if (!"GET".equals(method) || !"/health".equals(path)) {
        writeResponse(out, 404, "Not Found", "{\"error\":\"not_found\"}");
        return;
      }
      org.json.JSONObject json = new org.json.JSONObject();
      json.put("service", "mystore-lan");
      json.put("status", running ? "ready" : "stopped");
      json.put("stage", "foundation");
      json.put("port", PORT);
      writeResponse(out, 200, "OK", json.toString());
    } catch (java.net.SocketTimeoutException e) {
      android.util.Log.w("MyStoreLAN", "Client request timed out");
    } catch (Exception e) {
      android.util.Log.w("MyStoreLAN", "Client request failed", e);
    }
  }

  private void writeResponse(OutputStream out, int code, String reason, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    String crlf = "" + (char)13 + (char)10;
    String response = "HTTP/1.1 " + code + " " + reason + crlf
      + "Content-Type: application/json; charset=utf-8" + crlf
      + "Content-Length: " + bytes.length + crlf
      + "Cache-Control: no-store" + crlf
      + "Connection: close" + crlf + crlf;
    out.write(response.getBytes(StandardCharsets.UTF_8));
    out.write(bytes);
    out.flush();
  }

  private synchronized void stopServer() {
    unregisterLanService();
    running = false;
    try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
    serverSocket = null;
  }

  @Override public void onDestroy() { stopServer(); super.onDestroy(); }
  @Override public IBinder onBind(Intent intent) { return null; }
}