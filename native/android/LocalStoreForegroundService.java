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

  @Override public void onCreate() { super.onCreate(); createChannel(); }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && ACTION_STOP.equals(intent.getAction())) {
      stopServer(); stopForeground(true); stopSelf(); return START_NOT_STICKY;
    }
    startForeground(18765, notification());
    startServer();
    return START_STICKY;
  }

  private void createChannel() {
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel channel = new NotificationChannel("mystore_lan", "MyStore koneksi toko", NotificationManager.IMPORTANCE_LOW);
      channel.setDescription("Menjaga layanan transaksi lokal MyStore tetap aktif.");
      ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
    }
  }

  private Notification notification() {
    Notification.Builder builder = Build.VERSION.SDK_INT >= 26
      ? new Notification.Builder(this, "mystore_lan") : new Notification.Builder(this);
    return builder.setContentTitle("MyStore — koneksi toko aktif")
      .setContentText("Menunggu koneksi perangkat kasir di jaringan Wi-Fi toko")
      .setSmallIcon(android.R.drawable.stat_notify_sync_noanim).setOngoing(true).build();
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
          Socket client = serverSocket.accept();
          new Thread(() -> handle(client), "MyStore-LAN-client").start();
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
        @Override public void onServiceRegistered(NsdServiceInfo serviceInfo) { android.util.Log.i("MyStoreLAN", "Owner service published"); }
        @Override public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) { android.util.Log.e("MyStoreLAN", "NSD registration failed: " + errorCode); }
        @Override public void onServiceUnregistered(NsdServiceInfo serviceInfo) {}
        @Override public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) { android.util.Log.w("MyStoreLAN", "NSD unregistration failed: " + errorCode); }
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
    try (Socket client = socket;
         BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
         OutputStream out = client.getOutputStream()) {
      client.setSoTimeout(8000);
      String requestLine = in.readLine();
      if (requestLine == null || requestLine.length() > 2048) {
        writeResponse(out, 400, "Bad Request", "{\"error\":\"invalid_request\"}"); return;
      }
      String[] parts = requestLine.split(" ");
      if (parts.length < 2) { writeResponse(out, 400, "Bad Request", "{\"error\":\"invalid_request\"}"); return; }
      String method = parts[0], path = parts[1];
      int headerBytes = 0, contentLength = 0;
      String authorization = "", line;
      while ((line = in.readLine()) != null && !line.isEmpty()) {
        headerBytes += line.length();
        if (headerBytes > 16384) { writeResponse(out, 431, "Request Header Fields Too Large", "{\"error\":\"headers_too_large\"}"); return; }
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("content-length:")) contentLength = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
        if (lower.startsWith("authorization:")) authorization = line.substring(line.indexOf(':') + 1).trim();
      }
      if ("GET".equals(method) && "/health".equals(path)) {
        JSONObject health = new JSONObject();
        health.put("service", "mystore-lan"); health.put("status", running ? "ready" : "stopped");
        health.put("stage", "employee-transactions"); health.put("port", PORT);
        writeResponse(out, 200, "OK", health.toString()); return;
      }
      if ("GET".equals(method) && "/catalog".equals(path)) {
        String deviceToken = authorization.startsWith("Bearer ") ? authorization.substring(7) : "";
        String registered = getSharedPreferences("mystore_owner_devices", MODE_PRIVATE).getString(deviceToken, null);
        if (registered == null || deviceToken.length() < 32) {
          writeResponse(out, 401, "Unauthorized", "{\"error\":\"invalid_device_token\"}"); return;
        }
        String[] identity = registered.split("\\|", 3);
        if (identity.length != 3) { writeResponse(out, 401, "Unauthorized", "{\"error\":\"invalid_device_token\"}"); return; }
        JSONArray catalog = OwnerLedger.readCatalog(this, identity[1], identity[2]);
        JSONObject result = new JSONObject(); result.put("store_id", identity[1]); result.put("branch_id", identity[2]); result.put("products", catalog);
        writeResponse(out, 200, "OK", result.toString()); return;
      }
      if (!"POST".equals(method) || (!"/pair".equals(path) && !"/transactions".equals(path))) {
        writeResponse(out, 404, "Not Found", "{\"error\":\"not_found\"}"); return;
      }
      int maxBody = "/pair".equals(path) ? 8192 : 65536;
      if (contentLength < 1 || contentLength > maxBody) {
        writeResponse(out, 413, "Payload Too Large", "{\"error\":\"invalid_body_size\"}"); return;
      }
      char[] bodyChars = new char[contentLength];
      int bodyRead = 0;
      while (bodyRead < contentLength) {
        int count = in.read(bodyChars, bodyRead, contentLength - bodyRead);
        if (count < 0) break;
        bodyRead += count;
      }
      if (bodyRead != contentLength) { writeResponse(out, 400, "Bad Request", "{\"error\":\"incomplete_body\"}"); return; }
      JSONObject body = new JSONObject(new String(bodyChars));

      if ("/pair".equals(path)) {
        String accessToken = body.optString("access_token", "");
        if (accessToken.isEmpty() || !authorization.equals("Bearer " + accessToken)) {
          writeResponse(out, 401, "Unauthorized", "{\"error\":\"missing_session\"}"); return;
        }
        JSONObject user = verifySupabaseUser(accessToken);
        if (user == null) { writeResponse(out, 401, "Unauthorized", "{\"error\":\"invalid_session\"}"); return; }
        JSONObject profile = fetchProfile(accessToken, user.optString("id"));
        if (profile == null || !"employee".equals(profile.optString("role")) || !profile.optBoolean("is_active", false)) {
          writeResponse(out, 403, "Forbidden", "{\"error\":\"active_employee_required\"}"); return;
        }
        String identity = profile.getString("id") + "|" + profile.getString("store_id") + "|" + profile.getString("branch_id");
        android.content.SharedPreferences devices = getSharedPreferences("mystore_owner_devices", MODE_PRIVATE);
        String deviceToken = null;
        for (java.util.Map.Entry<String, ?> entry : devices.getAll().entrySet()) {
          if (identity.equals(String.valueOf(entry.getValue()))) { deviceToken = entry.getKey(); break; }
        }
        if (deviceToken == null) deviceToken = UUID.randomUUID().toString() + UUID.randomUUID().toString();
        JSONObject paired = new JSONObject();
        paired.put("employee_id", profile.getString("id"));
        paired.put("store_id", profile.getString("store_id"));
        paired.put("branch_id", profile.getString("branch_id"));
        paired.put("device_token", deviceToken);
        devices.edit().putString(deviceToken, identity).apply();
        writeResponse(out, 200, "OK", paired.toString()); return;
      }

      String deviceToken = authorization.startsWith("Bearer ") ? authorization.substring(7) : "";
      String registered = getSharedPreferences("mystore_owner_devices", MODE_PRIVATE).getString(deviceToken, null);
      if (registered == null || deviceToken.length() < 32) {
        writeResponse(out, 401, "Unauthorized", "{\"error\":\"invalid_device_token\"}"); return;
      }
      String[] identity = registered.split("\\|", 3);
      JSONArray items = body.optJSONArray("items");
      String invoice = body.optString("invoice", "");
      if (identity.length != 3 || invoice.isEmpty() ||
          !identity[0].equals(body.optString("cashierId")) ||
          !identity[1].equals(body.optString("store_id")) ||
          !identity[2].equals(body.optString("branch_id")) ||
          items == null || items.length() == 0) {
        writeResponse(out, 400, "Bad Request", "{\"error\":\"invalid_transaction\"}"); return;
      }
      for (int i = 0; i < items.length(); i++) {
        JSONObject item = items.optJSONObject(i);
        if (item == null || item.optInt("qty", 0) < 1 || item.optDouble("price", -1) < 0) {
          writeResponse(out, 400, "Bad Request", "{\"error\":\"invalid_item\"}"); return;
        }
      }
      ContentValues values = new ContentValues();
      values.put("invoice", invoice); values.put("employee_id", identity[0]); values.put("store_id", identity[1]); values.put("branch_id", identity[2]);
      values.put("payload", body.toString()); values.put("received_at", System.currentTimeMillis());
      long rowId = new OwnerLedger(this).getWritableDatabase()
        .insertWithOnConflict("transactions", null, values, SQLiteDatabase.CONFLICT_IGNORE);
      JSONObject ack = new JSONObject();
      ack.put("accepted", true); ack.put("invoice", invoice); ack.put("already_received", rowId == -1);
      writeResponse(out, 200, "OK", ack.toString());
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
      connection.setRequestMethod("GET"); connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
      connection.setRequestProperty("apikey", SUPABASE_ANON_KEY);
      connection.setRequestProperty("Authorization", "Bearer " + token);
      if (connection.getResponseCode() != 200) return null;
      return new JSONObject(readHttpBody(connection));
    } catch (Exception e) { android.util.Log.w("MyStoreLAN", "Supabase user verification failed", e); return null; }
    finally { if (connection != null) connection.disconnect(); }
  }

  private JSONObject fetchProfile(String token, String userId) {
    HttpURLConnection connection = null;
    try {
      String query = SUPABASE_URL + "/rest/v1/profiles?id=eq." + URLEncoder.encode(userId, "UTF-8") + "&select=id,store_id,branch_id,role,is_active";
      connection = (HttpURLConnection)new URL(query).openConnection();
      connection.setRequestMethod("GET"); connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
      connection.setRequestProperty("apikey", SUPABASE_ANON_KEY);
      connection.setRequestProperty("Authorization", "Bearer " + token);
      if (connection.getResponseCode() != 200) return null;
      JSONArray rows = new JSONArray(readHttpBody(connection));
      return rows.length() == 1 ? rows.getJSONObject(0) : null;
    } catch (Exception e) { android.util.Log.w("MyStoreLAN", "Profile verification failed", e); return null; }
    finally { if (connection != null) connection.disconnect(); }
  }

  private String readHttpBody(HttpURLConnection connection) throws IOException {
    try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[4096]; int count;
      while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
      return output.toString("UTF-8");
    }
  }

  static class OwnerLedger extends SQLiteOpenHelper {
    OwnerLedger(android.content.Context context) { super(context, "mystore_owner_ledger.db", null, 3); }
    @Override public void onCreate(SQLiteDatabase db) {
      db.execSQL("CREATE TABLE transactions (id INTEGER PRIMARY KEY AUTOINCREMENT, invoice TEXT NOT NULL UNIQUE, employee_id TEXT NOT NULL, store_id TEXT NOT NULL, branch_id TEXT NOT NULL, payload TEXT NOT NULL, received_at INTEGER NOT NULL)");
      db.execSQL("CREATE INDEX transactions_store_received ON transactions(store_id, branch_id, received_at)");
      db.execSQL("CREATE TABLE products (id TEXT NOT NULL, store_id TEXT NOT NULL, branch_id TEXT NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(store_id,branch_id,id))");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
      if (oldVersion < 2) db.execSQL("CREATE TABLE IF NOT EXISTS products (id TEXT NOT NULL, store_id TEXT NOT NULL, branch_id TEXT NOT NULL DEFAULT '', payload TEXT NOT NULL, PRIMARY KEY(store_id,branch_id,id))");
      if (oldVersion < 3) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN branch_id TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE products RENAME TO products_legacy");
        db.execSQL("CREATE TABLE products (id TEXT NOT NULL, store_id TEXT NOT NULL, branch_id TEXT NOT NULL DEFAULT '', payload TEXT NOT NULL, PRIMARY KEY(store_id,branch_id,id))");
        db.execSQL("INSERT INTO products(id,store_id,branch_id,payload) SELECT id,store_id,'',payload FROM products_legacy");
        db.execSQL("DROP TABLE products_legacy");
      }
    }
    static void saveCatalog(android.content.Context context, String storeId, String branchId, JSONArray products) {
      SQLiteDatabase db = new OwnerLedger(context).getWritableDatabase();
      db.beginTransaction();
      try {
        db.delete("products", "store_id=? AND branch_id=?", new String[]{storeId,branchId});
        for (int i=0;i<products.length();i++) {
          JSONObject product=products.optJSONObject(i); if(product==null) continue;
          ContentValues values=new ContentValues(); values.put("id",product.optString("id")); values.put("store_id",storeId); values.put("branch_id",branchId); values.put("payload",product.toString());
          db.insertWithOnConflict("products",null,values,SQLiteDatabase.CONFLICT_REPLACE);
        }
        db.setTransactionSuccessful();
      } finally { db.endTransaction(); }
    }
    static JSONArray readCatalog(android.content.Context context, String storeId, String branchId) {
      JSONArray result=new JSONArray();
      try (android.database.Cursor cursor=new OwnerLedger(context).getReadableDatabase().query("products",new String[]{"payload"},"store_id=? AND branch_id=?",new String[]{storeId,branchId},null,null,"id")) {
        while(cursor.moveToNext()) result.put(new JSONObject(cursor.getString(0)));
      } catch(Exception e) { android.util.Log.e("MyStoreLAN","Read catalog failed",e); }
      return result;
    }
    static JSONArray readTransactions(android.content.Context context, String storeId, String branchId) {
      JSONArray result=new JSONArray();
      try (android.database.Cursor cursor=new OwnerLedger(context).getReadableDatabase().query("transactions",new String[]{"payload","received_at"},"store_id=? AND branch_id=?",new String[]{storeId,branchId},null,null,"received_at ASC")) {
        while(cursor.moveToNext()) { JSONObject row=new JSONObject(); row.put("payload",new JSONObject(cursor.getString(0))); row.put("received_at",cursor.getLong(1)); result.put(row); }
      } catch(Exception e) { android.util.Log.e("MyStoreLAN","Read transactions failed",e); }
      return result;
    }
  }

  private void writeResponse(OutputStream out, int code, String reason, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    String crlf = "" + (char)13 + (char)10;
    String response = "HTTP/1.1 " + code + " " + reason + crlf
      + "Content-Type: application/json; charset=utf-8" + crlf
      + "Content-Length: " + bytes.length + crlf
      + "Cache-Control: no-store" + crlf + "Connection: close" + crlf + crlf;
    out.write(response.getBytes(StandardCharsets.UTF_8)); out.write(bytes); out.flush();
  }

  private synchronized void stopServer() {
    unregisterLanService(); running = false;
    try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
    serverSocket = null;
  }

  @Override public void onDestroy() { stopServer(); super.onDestroy(); }
  @Override public IBinder onBind(Intent intent) { return null; }
}