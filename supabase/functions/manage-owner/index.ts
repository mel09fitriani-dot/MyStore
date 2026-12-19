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
  const { data: owner, error: profileError } = await admin.from("profiles")
    .select("id,role,is_active").eq("id", user.id).single();
  if (profileError || !owner || owner.role !== "owner" || !owner.is_active)
    return json({ error: "Hanya Owner aktif yang dapat mengubah profil ini." }, 403);

  const body = await req.json().catch(() => ({}));
  const fullName = String(body.full_name || "").trim();
  if (!fullName || fullName.length > 80) return json({ error: "Nama Owner wajib diisi (maksimal 80 karakter)." }, 400);

  const { error: authUpdateError } = await admin.auth.admin.updateUserById(user.id, {
    user_metadata: { ...(user.user_metadata || {}), full_name: fullName, name: fullName },
  });
  if (authUpdateError) return json({ error: "Gagal memperbarui akun: " + authUpdateError.message }, 400);

  const { error: updateError } = await admin.from("profiles").update({ full_name: fullName }).eq("id", user.id);
  if (updateError) return json({ error: "Gagal memperbarui profil Owner: " + updateError.message }, 400);

  return json({ success: true, full_name: fullName });
});
