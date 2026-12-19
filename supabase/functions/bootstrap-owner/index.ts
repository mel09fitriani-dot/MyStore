import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  const url = Deno.env.get("SUPABASE_URL")!;
  const anon = Deno.env.get("SUPABASE_ANON_KEY")!;
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const authHeader = req.headers.get("Authorization") || "";
  const caller = createClient(url, anon, { global: { headers: { Authorization: authHeader } } });
  const { data: { user }, error } = await caller.auth.getUser();
  if (error || !user) return json({ error: "Unauthorized" }, 401);
  const admin = createClient(url, service);
  const fullName = String(user.user_metadata?.full_name || user.user_metadata?.name || user.email?.split("@")[0] || "Owner").trim();
  const { data, error: bootstrapError } = await admin.rpc("bootstrap_first_owner", {
    p_user_id: user.id, p_full_name: fullName, p_store_name: "MyStore",
  });
  if (bootstrapError) return json({ error: bootstrapError.message }, 409);
  return json({ success: true, ...data });
});
