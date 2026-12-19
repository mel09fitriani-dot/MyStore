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
  if (ownerError || !owner || owner.role !== "owner" || !owner.is_active || !owner.store_id)
    return json({ error: "Hanya Owner aktif yang dapat menghapus karyawan." }, 403);

  const body = await req.json().catch(() => ({}));
  const employeeId = String(body.employee_id || "");
  if (!employeeId || employeeId === user.id) return json({ error: "ID karyawan tidak valid." }, 400);

  const { data: employee, error: employeeError } = await admin.from("profiles")
    .select("id,store_id,role").eq("id", employeeId).eq("store_id", owner.store_id).eq("role", "employee").single();
  if (employeeError || !employee) return json({ error: "Karyawan tidak ditemukan pada toko ini." }, 404);

  const { error: deleteError } = await admin.auth.admin.deleteUser(employeeId);
  if (deleteError) return json({ error: "Gagal menghapus akun karyawan: " + deleteError.message }, 400);

  return json({ success: true, employee_id: employeeId, deleted: true });
});
