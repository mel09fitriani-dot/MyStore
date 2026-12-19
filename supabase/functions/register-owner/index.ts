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

  const url = Deno.env.get("SUPABASE_URL");
  const anon = Deno.env.get("SUPABASE_ANON_KEY");
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !anon || !service) return json({ error: "Server auth configuration is incomplete" }, 500);

  const authHeader = req.headers.get("Authorization") || "";
  const caller = createClient(url, anon, { global: { headers: { Authorization: authHeader } } });
  const { data: { user }, error: authError } = await caller.auth.getUser();
  if (authError || !user) return json({ error: "Unauthorized" }, 401);

  const body = await req.json().catch(() => ({}));
  const fullName = String(body.full_name || user.user_metadata?.full_name || user.email?.split("@")[0] || "Owner").trim();
  const storeName = String(body.store_name || "").trim();
  const branchName = String(body.branch_name || "Cabang Utama").trim();
  if (!fullName || !storeName || !branchName) {
    return json({ error: "Nama Owner, nama toko, dan nama cabang wajib diisi." }, 400);
  }
  if (storeName.length > 100 || branchName.length > 100 || fullName.length > 100) {
    return json({ error: "Nama maksimal 100 karakter." }, 400);
  }

  const admin = createClient(url, service);
  const { data, error } = await admin.rpc("create_owner_tenant", {
    p_user_id: user.id,
    p_full_name: fullName,
    p_store_name: storeName,
    p_branch_name: branchName,
  });
  if (error) {
    console.error("Owner tenant provisioning failed:", error.message);
    return json({ error: error.message }, 409);
  }
  return json({ success: true, ...data });
});
