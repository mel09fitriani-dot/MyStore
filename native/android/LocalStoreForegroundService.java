package id.mystore.retail;

import android.app.*;
import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.net.HttpURLConnection;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

public class LocalStoreForegroundService extends Service {
  public static final String ACTION_START = "id.mystore.retail.START_LAN";
  public static final String ACTION_STOP = "id.mystore.retail.STOP_LAN";
  private static final int PORT = 18765;
  private static final String SUPABASE_URL = "https://jobqfkiycwbaovsvadcr.supabase.co";
  private static final String SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImpvYnFma2l5Y3diYW92c3ZhZGNyIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTc2MjcyMTUsImV4cCI6MjExMzIwMzIxNX0.yhVd1JGFfVGiXoPKaYYnzDlnUvTj8uA7V6TDAcE7tO0";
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
          android.util.Log.w("MyStoreLAN", "NSD unregistration fa  private void handle(Socket socket) {
    try (Socket s = socket;
         BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
         OutputStream out = s.getOutputStream()) {
      s.setSoTimeout(8000);
      String requestLine = in.readLine();
      if (requestLine == null || requestLine.length() > 2048) {
        writeResponse(out, 400, "Bad Request", "{\\"error\\":\\"invalid_request\\"}");
        return;
      }
      String[] parts = requestLine.split(" ");
      if (parts.length < 2) {
        writeResponse(out, 400, "Bad Request", "{\\"error\\":\\"invalid_request\\"}");
        return;
      }
      String method = parts[0], path = parts[1];
      int headerBytes = 0, contentLength = 0;
      String authorization = "", line;
      while ((line = in.readLine()) != null && !line.isEmpty()) {
        headerBytes += line.length();
        if (headerBytes > 16384) {
          writeResponse(out, 431, "Request Header Fields Too Large", "{\\"error\\":\\"headers_too_large\\"}");
          return;
        }
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("content-length:")) contentLength = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
        if (lower.startsWith("authorization:")) authorization = line.substring(line.indexOf(':') + 1).trim();
      }
      if ("GET".equals(method) && "/health".equals(path)) {
        JSONObject json = new JSONObject();
        json.put("service", "mystore-lan"); json.put("status", running ? "ready" : "stopped");
        json.put("stage", "employee-pairing"); json.put("port", PORT);
        writeResponse(out, 200, "OK", json.toString());
        return;
      }
      if ("POST".equals(method) && "/transactions".equals(path)) {
        if (contentLength < 1 || contentLength > 65536) {
          writeResponse(out, 413, "Payload Too Large", "{\\"error\\":\\"invalid_body_size\\"}");
          return;
        }
        String deviceToken = authorization.startsWith("Bearer ") ? authorization.substring(7) : "";
        String registered = getSharedPreferences("mystore_owner_devices", MODE_PRIVATE).getString(deviceToken, null);
        if (registered == null || deviceToken.length() < 32) {
          writeResponse(out, 401, "Unauthorized", "{\\"error\\":\\"invalid_device_token\\"}");
          return;
        }
        char[] transactionChars = new char[contentLength];
        int transactionRead = 0;
        while (transactionRead < contentLength) {
          int n = in.read(transactionChars, transactionRead, contentLength - transactionRead);
          if (n < 0) break;
          transactionRead += n;
        }
        if (transactionRead != contentLength) {
          writeResponse(out, 400, "Bad Request", "{\\"error\\":\\"incomplete_body\\"}");
          return;
        }
        JSONObject transaction = new JSONObject(new String(transactionChars));
        String invoice = transaction.optString("invoice", "");
        String[] identity = registered.split("\\|", 2);
        if (invoice.isEmpty() || identity.length != 2 || !identity[0].equals(transaction.optString("cashierId")) ||
            !identity[1].equals(transaction.optString("store_id")) || !transaction.has("items") ||
            !transaction.opt("items").getClass().equals(JSONArray.class) || transaction.getJSONArray("items").length() == 0) {
          writeResponse(out, 400, "Bad Request", "{\\"error\\":\\"invalid_transaction\\\"}");
          return;
        }
        ContentValues values = new ContentValues();
        values.put("invoice", invoice);
        values.put("employee_id", identity[0]);
        values.put("store_id", identity[1]);
        values.put("payload", transaction.toString());
        values.put("received_at", System.currentTimeMillis());
        long rowId = new OwnerLedger(this).getWritableDatabase().insertWithOnConflict("transactions", null, values, SQLiteDatabase.CONFLICT_IGNORE);
        boolean duplicate = rowId == -1;
        JSONObject ack = new JSONObject();
        ack.put("accepted", true); ack.put("invoice", invoice); ack.put("already_received", duplicate);
        writeResponse(out, 200, "OK", ack.toString());
        return;
      }
      if (!"POST".equals(method) || !"/pair".equals(path)) {
        writeResponse(out, 404, "Not Found", "{\\"error\\":\\"not_found\\"}");
        return;
      }
      if (contentLength < 1 || contentLength > 8192) {
        writeResponse(out, 413, "Payload Too Large", "{\\"error\\":\\"invalid_body_size\\"}");
        return;
      }
      char[] bodyChars = new char[contentLength];
      int read = 0;
      while (read < contentLength) {
        int n = in.read(bodyChars, read, contentLength - read);
        if (n < 0) break;
        read += n;
      }
      if (read != contentLength) {
        writeResponse(out, 400, "Bad Request", "{\\"error\\":\\"incomplete_body\\"}");
        return;
      }
      JSONObject body = new JSONObject(new String(bodyChars));
      String accessToken = body.optString("access_token", "");
      if (accessToken.isEmpty() || !authorization.equals("Bearer " + accessToken)) {
        writeResponse(out, 401, "Unauthorized", "{\\"error\\":\\"missing_session\\"}");
        return;
      }
      JSONObject user = verifySupabaseUser(accessToken);
      if (user == null) {
        writeResponse(out, 401, "Unauthorized", "{\\"error\\":\\"invalid_session\\"}");
        return;
      }
      JSONObject profile = fetchEmployeeProfile(accessToken, user.optString("id"));
      if (profile == null || !"employee".equals(profile.optString("role")) || !profile.optBoolean("is_active", false)) {
        writeResponse(out, 403, "Forbidden", "{\\"error\\":\\"active_employee_required\\"}");
        return;
      }
      String deviceToken = UUID.randomUUID().toString() + UUID.randomUUID().toString();
      JSONObject paired = new JSONObject();
      paired.put("employee_id", profile.getString("id"));
      paired.put("store_id", profile.getString("store_id"));
      paired.put("device_token", deviceToken);
      getSharedPreferences("mystore_owner_devices", MODE_PRIVATE).edit()
        .putString(deviceToken, profile.getString("id") + "|" + profile.getString("store_id")).apply();
      writeResponse(out, 200, "OK", paired.toString());
    } catch (java.net.SocketTimeoutException e) {
      android.util.Log.w("MyStoreLAN", "Client request timed out");
    } catch (Exception e) {
      android.util.Log.w("MyStoreLAN", "Client request failed", e);
    }
  }

  private JSONObject verifySupabaseUser(String token) {
    HttpURLConnection connection = null;
    try {
      connection = (HttpURLConnection)new URL(SUPABASE_URL + "/auth/v1/user").openConnection();
      connection.setRequestMethod("GET");
      connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
      connection.setRequestProperty("apikey", SUPABASE_ANON_KEY);
      connection.setRequestProperty("Authorization", "Bearer " + token);
      if (connection.getResponseCode() != 200) return null;
      return new JSONObject(readHttpBody(connection));
    } catch (Exception e) { android.util.Log.w("MyStoreLAN", "Supabase user verification failed", e); return null; }
    finally { if (connection != null) connection.disconnect(); }
  }

  private JSONObject fetchEmployeeProfile(String token, String userId) {
    HttpURLConnection connection = null;
    try {
      String query = SUPABASE_URL + "/rest/v1/profiles?id=eq." + URLEncoder.encode(userId, "UTF-8") + "&select=id,store_id,role,is_active";
      connection = (HttpURLConnection)new URL(query).openConnection();
      connection.setRequestMethod("GET");
      connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
      connection.setRequestProperty("apikey", SUPABASE_ANON_KEY);
      connection.setRequestProperty("Authorization", "Bearer " + token);
      if (connection.getResponseCode() != 200) return null;
      JSONArray rows = new JSONArray(readHttpBody(connection));
      return rows.length() == 1 ? rows.getJSONObject(0) : null;
    } catch (Exception e) { android.util.Log.w("MyStoreLAN", "Employee profile verification failed", e); return null; }
    finally { if (connection != null) connection.disconnect(); }
  }

  private String readHttpBody(HttpURLConnection connection) throws IOException {
    try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[4096]; int count;
      while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
      return output.toString("UTF-8");
    }
  }
son.JSONObject();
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

  private static class OwnerLedger extends SQLiteOpenHelper {
    OwnerLedger(android.content.Context context) { super(context, "mystore_owner_ledger.db", null, 1); }
    @Override public void onCreate(SQLiteDatabase db) {
      db.execSQL("CREATE TABLE transactions (id INTEGER PRIMARY KEY AUTOINCREMENT, invoice TEXT NOT NULL UNIQUE, employee_id TEXT NOT NULL, store_id TEXT NOT NULL, payload TEXT NOT NULL, received_at INTEGER NOT NULL)");
      db.execSQL("CREATE INDEX transactions_store_received ON transactions(store_id, received_at)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}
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