// Server-only upload broker. The service-role key is supplied by Supabase at runtime,
// never returned to the browser. The private directory capability scopes this operation.
const cors = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, apikey, content-type',
  'Access-Control-Allow-Methods': 'POST, OPTIONS',
  'Cache-Control': 'no-store',
};
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {
  status, headers: { ...cors, 'Content-Type': 'application/json' },
});
const MAX_BYTES = 4 * 1024 * 1024;
const MAX_BODY = 6 * 1024 * 1024;
async function readBounded(req: Request): Promise<string> {
  if (!req.body) throw Error('missing body');
  const reader = req.body.getReader(), decoder = new TextDecoder();
  let size = 0, text = '';
  for (;;) {
    const { value, done } = await reader.read(); if (done) break;
    size += value.byteLength; if (size > MAX_BODY) { await reader.cancel(); throw Error('too large'); }
    text += decoder.decode(value, { stream: true });
  }
  return text + decoder.decode();
}
function validImage(bytes: Uint8Array, type: string): boolean {
  const has = (a: number[]) => a.every((n, i) => bytes[i] === n);
  if (type === 'image/png') return has([137,80,78,71,13,10,26,10]);
  if (type === 'image/jpeg') return has([255,216,255]);
  if (type === 'image/gif') return has([71,73,70,56]) && (bytes[4] === 55 || bytes[4] === 57) && bytes[5] === 97;
  if (type === 'image/webp') return has([82,73,70,70]) && [87,69,66,80].every((n,i) => bytes[i+8] === n);
  return false;
}
Deno.serve(async req => {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: cors });
  if (req.method !== 'POST') return json({ error: 'Method not allowed' }, 405);
  try {
    const raw = await readBounded(req);
    const body = JSON.parse(raw);
    if (typeof body.p_key !== 'string' || body.p_key.length < 32 || body.p_key.length > 256) return json({ error: 'Unauthorized' }, 403);
    const base = Deno.env.get('SUPABASE_URL'), service = Deno.env.get('SUPABASE_SERVICE_ROLE_KEY');
    if (!base || !service) return json({ error: 'Upload service unavailable' }, 503);
    const auth = { apikey: service, Authorization: 'Bearer ' + service, 'Content-Type': 'application/json' };
    const check = await fetch(base + '/rest/v1/rpc/csx_verify_directory_key', {
      method: 'POST', headers: auth, body: JSON.stringify({ p_key: body.p_key }),
    });
    if (!check.ok || await check.json() !== true) return json({ error: 'Unauthorized' }, 403);
    if (typeof body.data !== 'string' || typeof body.type !== 'string' || body.data.length > 5592408)
      return json({ error: 'Image is too large or invalid' }, 400);
    let binary: string;
    try { binary = atob(body.data); } catch (_) { return json({ error: 'Invalid image data' }, 400); }
    if (binary.length === 0 || binary.length > MAX_BYTES) return json({ error: 'Image must be at most 4 MB' }, 400);
    const bytes = Uint8Array.from(binary, c => c.charCodeAt(0));
    if (!validImage(bytes, body.type)) return json({ error: 'Use a valid PNG, JPG, GIF or WebP image' }, 400);
    const ext: Record<string,string> = { 'image/png':'png', 'image/jpeg':'jpg', 'image/gif':'gif', 'image/webp':'webp' };
    const path = crypto.randomUUID() + '.' + ext[body.type];
    const upload = await fetch(base + '/storage/v1/object/csx-server-banners/' + path, {
      method: 'POST', headers: { apikey: service, Authorization: 'Bearer ' + service, 'Content-Type': body.type, 'x-upsert': 'false' }, body: bytes,
    });
    if (!upload.ok) return json({ error: 'Could not upload image' }, 503);
    return json({ url: base + '/storage/v1/object/public/csx-server-banners/' + path });
  } catch (_) { return json({ error: 'Invalid request or upload service unavailable' }, 400); }
});
