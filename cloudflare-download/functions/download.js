const REPO = "alamin7ah/our-talk-app";

function notFound() {
  return new Response(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="theme-color" content="#eaf6ff"><title>Download unavailable — Duo Talk</title><style>*{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;padding:24px;background:linear-gradient(180deg,#eaf6ff,#fff);font-family:system-ui,-apple-system,"Segoe UI",sans-serif;color:#10243e}.card{max-width:440px;text-align:center;background:#fff;border:1px solid #d6eaf8;border-radius:24px;padding:36px 28px;box-shadow:0 18px 55px #17395712}.mark{font-size:42px;color:#0b8fe8}h1{margin:12px 0;font-size:26px}p{color:#6b7c93;line-height:1.6}a{display:inline-block;margin-top:14px;padding:12px 20px;border-radius:12px;background:#0b8fe8;color:white;text-decoration:none;font-weight:700}</style></head><body><main class="card"><div class="mark">Duo Talk</div><h1>Download temporarily unavailable</h1><p>The latest Android app file is not available right now. Please try again later.</p><a href="/">Back to Duo Talk</a></main></body></html>`, {
    status: 404,
    headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" }
  });
}

export async function onRequest({ request }) {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return new Response("Method Not Allowed", { status: 405, headers: { Allow: "GET, HEAD" } });
  }

  try {
    const releaseResponse = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, {
      headers: { Accept: "application/vnd.github+json", "User-Agent": "DuoTalk-Download-Service" },
      cf: { cacheTtl: 60, cacheEverything: true }
    });
    if (!releaseResponse.ok) return notFound();

    const release = await releaseResponse.json();
    const asset = (release.assets || []).find(item =>
      item.state === "uploaded" && item.name && item.name.toLowerCase().endsWith(".apk")
    );
    if (!asset || !asset.browser_download_url) return notFound();

    const fileResponse = await fetch(asset.browser_download_url, {
      headers: { Accept: "application/octet-stream", "User-Agent": "DuoTalk-Download-Service" },
      redirect: "follow"
    });
    if (!fileResponse.ok || !fileResponse.body) return notFound();

    const safeName = String(asset.name).replace(/[^a-zA-Z0-9._-]/g, "_");
    const headers = new Headers({
      "content-type": "application/vnd.android.package-archive",
      "content-disposition": `attachment; filename="${safeName}"`,
      "cache-control": "no-store",
      "x-content-type-options": "nosniff"
    });
    const length = fileResponse.headers.get("content-length");
    if (length) headers.set("content-length", length);

    return new Response(request.method === "HEAD" ? null : fileResponse.body, {
      status: 200,
      headers
    });
  } catch {
    return notFound();
  }
}
