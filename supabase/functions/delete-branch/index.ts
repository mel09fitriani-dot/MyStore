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
  if (!url || !anon || !service) return json({ error: "Konfigurasi server belum lengkap." }, 500);

  const authHeader = req.headers.get("Authorization") || "";
  const caller = createClient(url, anon, { global: { headers: { Authorization: authHeader } } });
  const { data: { user }, error: authError } = await caller.auth.getUser();
  if (authError || !user) return json({ error: "Unauthorized" }, 401);

  const body = await req.json().catch(() => ({}));
  const branchId = String(body.branch_id || "");
  const fallbackBranchId = String(body.fallback_branch_id || "");
  if (!branchId || !fallbackBranchId || branchId === fallbackBranchId)
    return json({ error: "Cabang yang dihapus atau cabang pengganti tidak valid." }, 400);

  const admin = createClient(url, service);
  const { data: result, error } = await admin.rpc("permanently_delete_store_branch", {
    p_owner_id: user.id,
    p_branch_id: branchId,
    p_fallback_branch_id: fallbackBranchId,
  });
  if (error) return json({ error: "Penghapusan cabang gagal: " + error.message }, 400);
  if (!result?.success) return json({ error: "Server tidak mengonfirmasi penghapusan cabang." }, 500);

  const employeeIds: string[] = Array.isArray(result.employee_ids) ? result.employee_ids : [];
  const authCleanupErrors: string[] = [];
  for (const employeeId of employeeIds) {
    const { error: deleteError } = await admin.auth.admin.deleteUser(employeeId);
    if (deleteError && !/not found|user not found/i.test(deleteError.message))
      authCleanupErrors.push(employeeId + ": " + deleteError.message);
  }

  return json({
    success: true,
    branch_id: branchId,
    branch_name: result.branch_name,
    deleted_employee_accounts: employeeIds.length - authCleanupErrors.length,
    auth_cleanup_errors: authCleanupErrors,
  });
});
