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
  let { data: owner, error: profileError } = await admin.from("profiles")
    .select("id,store_id,branch_id,role,is_active").eq("id", user.id).maybeSingle();

  // Safe recovery: only the earliest Auth account can be promoted by the
  // database RPC. The SQL function serializes bootstrap and refuses if a
  // different active Owner already exists.
  if (profileError || !owner || owner.role !== "owner" || !owner.is_active) {
    const fullName = String(user.user_metadata?.full_name || user.user_metadata?.name || user.email?.split("@")[0] || "Owner").trim();
    const { error: bootstrapError } = await admin.rpc("bootstrap_first_owner", {
      p_user_id: user.id,
      p_full_name: fullName,
      p_store_name: "MyStore",
    });
    if (!bootstrapError) {
      const retry = await admin.from("profiles")
        .select("id,store_id,branch_id,role,is_active").eq("id", user.id).maybeSingle();
      owner = retry.data;
      profileError = retry.error;
    } else {
      console.error("Owner bootstrap recovery failed:", bootstrapError.message);
      return json({ error: "Profil Owner belum aktif. Aktivasi akun pertama gagal: " + bootstrapError.message }, 403);
    }
  }
  if (profileError || !owner || owner.role !== "owner" || !owner.is_active || !owner.store_id)
    return json({ error: "Profil Owner belum aktif atau belum terhubung ke toko. " + (profileError?.message || "Periksa profil akun pertama dan konfigurasi bootstrap.") }, 403);

  const body = await req.json().catch(() => ({}));
  const branch_id = String(body.branch_id || owner.branch_id || "");
  const full_name = String(body.full_name || "").trim();
  let phone = String(body.phone || "").replace(/[\s()-]/g, "");
  const password = String(body.password || "");
  if (phone.startsWith("0")) phone = "+62" + phone.slice(1);
  if (/^62/.test(phone)) phone = "+" + phone;
  if (!/^\+62[0-9]{8,13}$/.test(phone) || !full_name || password.length < 8)
    return json({ error: "Nama wajib diisi, nomor HP Indonesia harus valid, password minimal 8 karakter." }, 400);
  if (!branch_id) return json({ error: "Cabang penempatan wajib dipilih." }, 400);
  const { data: branch, error: branchError } = await admin.from("branches")
    .select("id,name").eq("id", branch_id).eq("store_id", owner.store_id).eq("is_active", true).maybeSingle();
  if (branchError) return json({ error: "Gagal memeriksa cabang: " + branchError.message }, 500);
  if (!branch) return json({ error: "Cabang tidak valid atau bukan milik toko Owner ini." }, 400);

  const { data: existingProfile, error: phoneLookupError } = await admin.from("profiles")
    .select("id,full_name,branch_id").eq("phone", phone).maybeSingle();
  if (phoneLookupError) return json({ error: "Gagal memeriksa nomor HP: " + phoneLookupError.message }, 500);
  if (existingProfile) return json({
    error: "Nomor HP sudah digunakan oleh akun karyawan " + (existingProfile.full_name || "") + ". Gunakan nomor lain atau ubah penempatan akun yang sudah ada."
  }, 409);

  const employee_code = "EMP-" + crypto.randomUUID().slice(0, 8).toUpperCase();
  // Employee login uses a private synthetic email; the employee enters their
  // Indonesian phone number in the app, which is converted to this identity.
  const loginEmail = "employee." + phone.replace(/\D/g, "") + "@login.mystore.app";
  let employeeUser: any = null;
  let createdNow = false;
  const { data: authList, error: listError } = await admin.auth.admin.listUsers({ page: 1, perPage: 1000 });
  if (listError) return json({ error: "Gagal memeriksa akun login karyawan: " + listError.message }, 500);
  const orphan = authList.users.find((candidate: any) => candidate.email?.toLowerCase() === loginEmail.toLowerCase());
  if (orphan) {
    const { data: linkedProfile, error: linkedProfileError } = await admin.from("profiles")
      .select("id").eq("id", orphan.id).maybeSingle();
    if (linkedProfileError) return json({ error: "Gagal memeriksa profil akun lama: " + linkedProfileError.message }, 500);
    if (linkedProfile) return json({ error: "Nomor HP ini sudah terhubung ke akun lain. Gunakan nomor lain atau kelola akun yang sudah ada." }, 409);
    const { data: updated, error: updateError } = await admin.auth.admin.updateUserById(orphan.id, {
      password, email_confirm: true,
      user_metadata: { ...(orphan.user_metadata || {}), full_name, employee_code, store_id: owner.store_id, branch_id, phone },
    });
    if (updateError || !updated.user) return json({ error: "Gagal memulihkan akun login lama: " + (updateError?.message || "Akun tidak ditemukan.") }, 400);
    employeeUser = updated.user;
  } else {
    const { data: created, error: createError } = await admin.auth.admin.createUser({
      email: loginEmail, email_confirm: true, password,
      user_metadata: { full_name, employee_code, store_id: owner.store_id, branch_id, phone },
    });
    if (createError || !created.user) return json({ error: "Gagal membuat akun login karyawan: " + (createError?.message || "Supabase Auth tidak mengembalikan user.") }, 400);
    employeeUser = created.user;
    createdNow = true;
  }

  const { error: insertError } = await admin.from("profiles").insert({
    id: employeeUser.id, store_id: owner.store_id, branch_id, full_name, role: "employee",
    is_active: true, phone, employee_code,
  });
  if (insertError) {
    if (createdNow) await admin.auth.admin.deleteUser(employeeUser.id);
    return json({ error: "Akun login tersedia, tetapi profil karyawan gagal disimpan: " + insertError.message }, 400);
  }
  return json({ success: true, employee_code, full_name, phone, branch_id, branch_name: branch.name });
});
