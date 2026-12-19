import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  const json = (body: unknown, status = 200) =>
    new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  const url = Deno.env.get("SUPABASE_URL")!;
  const anon = Deno.env.get("SUPABASE_ANON_KEY")!;
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const authHeader = req.headers.get("Authorization") || "";
  const caller = createClient(url, anon, { global: { headers: { Authorization: authHeader } } });
  const { data: { user }, error: authError } = await caller.auth.getUser();
  if (authError || !user) return json({ error: "Unauthorized" }, 401);

  const admin = createClient(url, service);
  const { data: owner, error: ownerError } = await admin.from("profiles")
    .select("id,store_id,role,is_active").eq("id", user.id).single();
  if (ownerError || !owner || owner.role !== "owner" || !owner.is_active)
    return json({ error: "Hanya Owner aktif yang dapat mengelola karyawan." }, 403);

  const body = await req.json().catch(() => ({}));
  const employeeId = String(body.employee_id || "");
  if (!employeeId) return json({ error: "Employee ID wajib diisi." }, 400);
  const { data: employee, error: employeeError } = await admin.from("profiles")
    .select("id,store_id,role").eq("id", employeeId).eq("store_id", owner.store_id).eq("role", "employee").single();
  if (employeeError || !employee) return json({ error: "Karyawan tidak ditemukan pada toko ini." }, 404);

  const updates: Record<string, unknown> = {};
  const authUpdates: Record<string, unknown> = {};
  if (body.full_name !== undefined) {
    const fullName = String(body.full_name).trim();
    if (!fullName) return json({ error: "Nama karyawan tidak boleh kosong." }, 400);
    updates.full_name = fullName;
    authUpdates.user_metadata = { full_name: fullName };
  }
  if (body.phone !== undefined) {
    let phone = String(body.phone || "").replace(/[\s()-]/g, "");
    if (phone.startsWith("0")) phone = "+62" + phone.slice(1);
    if (/^62/.test(phone)) phone = "+" + phone;
    if (!/^\+62[0-9]{8,13}$/.test(phone)) return json({ error: "Nomor HP Indonesia tidak valid." }, 400);
    updates.phone = phone;
    // Migrate existing phone-only accounts to internal email-password login.
    authUpdates.email = "employee." + phone.replace(/\D/g, "") + "@login.mystore.app";
    authUpdates.email_confirm = true;
    authUpdates.user_metadata = { phone };
  }
  if (body.password !== undefined && String(body.password).length > 0) {
    if (String(body.password).length < 8) return json({ error: "Password minimal 8 karakter." }, 400);
    authUpdates.password = String(body.password);
  }
  if (body.branch_id !== undefined) {
    const branchId = String(body.branch_id || "");
    const { data: branch, error: branchError } = await admin.from("branches")
      .select("id").eq("id", branchId).eq("store_id", owner.store_id).eq("is_active", true).maybeSingle();
    if (branchError || !branch) return json({ error: "Cabang tidak valid atau bukan milik toko Owner ini." }, 400);
    updates.branch_id = branchId;
  }
  if (body.is_active !== undefined) updates.is_active = Boolean(body.is_active);

  if (Object.keys(authUpdates).length) {
    const { error } = await admin.auth.admin.updateUserById(employeeId, authUpdates);
    if (error) return json({ error: "Gagal memperbarui akun login: " + error.message }, 400);
  }
  if (Object.keys(updates).length) {
    const { error } = await admin.from("profiles").update(updates).eq("id", employeeId).eq("store_id", owner.store_id);
    if (error) return json({ error: "Gagal memperbarui profil karyawan: " + error.message }, 400);
  }
  return json({ success: true, employee_id: employeeId, ...updates });
});
