/**
 * Cloudflare Worker:GitHub 反向代理,给 App 检查更新与下载提速。
 * 绑定自定义域名 gh.re-tikara.fun:
 *   /api/*  转发 GSAU-Card 与 GSAULife 的公开 Releases 接口
 *   /raw/*  转发甘农卡的引导页截图
 *   /RE-TikaRa/{GSAU-Card,GSAULife}/releases/...  转发发布页和下载
 * App 端 UpdateChecker 的 PROXY 常量与此域名保持一致。
 */
const RELEASE_API_PATHS = new Set([
  '/api/repos/RE-TikaRa/GSAULife/releases/latest',
  '/api/repos/RE-TikaRa/GSAU-Card/releases/latest',
])

const RELEASE_PATH = /^\/RE-TikaRa\/(?:GSAULife|GSAU-Card)\/releases\/(?:(?:tag|expanded_assets)\/[\w.+-]+|download\/[\w.+-]+\/[\w.+-]+)$/
const GUIDE_IMAGE_PATHS = new Set([1, 2, 3].map((index) =>
  `/raw/RE-TikaRa/ImgHosting/main/${encodeURIComponent(`2026年7月5日 GSAU-Card教程 (${index}).jpg`)}`,
))

export default {
  async fetch(request, env, context) {
    const url = new URL(request.url)
    const isApi = url.pathname.startsWith('/api/')
    if (isApi && (request.method !== 'GET' || !RELEASE_API_PATHS.has(url.pathname))) {
      return new Response('Not Found', { status: 404 })
    }
    if (!isApi && request.method !== 'GET' && request.method !== 'HEAD') {
      return new Response('Method Not Allowed', { status: 405 })
    }
    let target
    if (isApi) {
      target = 'https://api.github.com' + url.pathname.slice(4)
    } else if (GUIDE_IMAGE_PATHS.has(url.pathname)) {
      target = 'https://raw.githubusercontent.com' + url.pathname.slice(4) + url.search
    } else if (RELEASE_PATH.test(url.pathname)) {
      target = 'https://github.com' + url.pathname + url.search
    } else {
      return new Response('Not Found', { status: 404 })
    }
    const headers = {
      'User-Agent': 'GSAULife-Updater',
      'Accept': request.headers.get('Accept') || '*/*',
    }
    const range = request.headers.get('Range')
    if (range) headers.Range = range
    if (isApi && env.GITHUB_TOKEN) {
      headers.Authorization = 'Bearer ' + env.GITHUB_TOKEN
    }
    const cache = isApi ? caches.default : null
    const cacheKey = isApi ? new Request(url.origin + url.pathname + '?s-maxage=300') : null
    const cached = cacheKey && await cache.match(cacheKey)
    if (cached) return cached
    const response = await fetch(target, {
      method: request.method,
      headers,
      redirect: 'follow',
    })
    const responseHeaders = new Headers(response.headers)
    responseHeaders.set('Access-Control-Allow-Origin', '*')
    if (isApi && response.ok) responseHeaders.set('Cache-Control', 'public, max-age=0, s-maxage=300')
    const result = new Response(response.body, { status: response.status, headers: responseHeaders })
    if (cacheKey && response.ok) {
      context.waitUntil(cache.put(cacheKey, result.clone()))
    }
    return result
  },
}
