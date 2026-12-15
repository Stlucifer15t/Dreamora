/*
 * Dreamora JS host, part 2: the LNReader plugin contract.
 *
 * LNReader plugins are TypeScript compiled to CommonJS (`exports.default = new Plugin()`)
 * that import `@libs/fetch`, `@libs/storage`, `@libs/filterInputs`, `@libs/novelStatus`,
 * `@libs/isAbsoluteUrl`, `@/types/*` and npm packages (cheerio, htmlparser2, dayjs).
 * This file provides those modules and the entry points that JsPluginRuntime.kt calls:
 *
 *   __lnLoad(code)                 -> JSON {id, name, site, version, filters, hasSearch, hasPages, imageHeaders}
 *   __lnDispatch(method, argsJson) -> Promise<JSON text of the result>
 */
(function (g) {
  'use strict';

  // ── @libs/fetch ───────────────────────────────────────────────────────────
  // Same contract as LNReader's src/lib/fetch.ts: the helpers return '' on failure.
  var fetchApi = function (url, init) {
    return g.fetch(url, init);
  };
  var fetchText = async function (url, init, encoding) {
    try {
      var res = await g.fetch(url, init);
      if (!res.ok) return '';
      if (!encoding || /^utf-?8$/i.test(encoding)) return await res.text();
      return g.__native_decode(res._bodyBase64(), encoding);
    } catch (e) {
      return '';
    }
  };
  var fetchFile = async function (url, init) {
    try {
      var res = await g.fetch(url, init);
      if (!res.ok) return '';
      return res._bodyBase64();
    } catch (e) {
      return '';
    }
  };
  var fetchProto = function () {
    throw new Error('fetchProto is not supported by the Dreamora JS runtime');
  };
  var fetchViaWebview = async function () {
    return { ok: false, html: '' };
  };
  var fetchModule = {
    fetchApi: fetchApi,
    fetchText: fetchText,
    fetchFile: fetchFile,
    fetchProto: fetchProto,
    fetchViaWebview: fetchViaWebview,
  };
  g.__hostRegister('@libs/fetch', fetchModule);
  g.__hostRegister('@/lib/fetch', fetchModule);

  // ── storage (per source, persisted by the app) ───────────────────────────
  function Storage() {}
  Storage.prototype.get = function (key) {
    var raw = g.__native_storage_get(String(key));
    return raw === null || raw === undefined ? undefined : JSON.parse(raw);
  };
  Storage.prototype.set = function (key, value) {
    g.__native_storage_set(String(key), value === undefined ? null : JSON.stringify(value));
  };
  Storage.prototype.delete = function (key) {
    g.__native_storage_set(String(key), null);
  };
  Storage.prototype.clear = function () {
    g.__native_storage_clear();
  };
  var storage = new Storage();
  var storageModule = { storage: storage, localStorage: storage, sessionStorage: storage };
  g.__hostRegister('@libs/storage', storageModule);
  g.__hostRegister('@/lib/storage', storageModule);

  // ── types and helpers ─────────────────────────────────────────────────────
  var FilterTypes = {
    TextInput: 'Text',
    Picker: 'Picker',
    CheckboxGroup: 'Checkbox',
    Switch: 'Switch',
    ExcludableCheckboxGroup: 'XCheckbox',
    MultiText: 'MultiText',
  };
  var NovelStatus = {
    Unknown: 'Unknown',
    Ongoing: 'Ongoing',
    Completed: 'Completed',
    Licensed: 'Licensed',
    PublishingFinished: 'Publishing Finished',
    Cancelled: 'Cancelled',
    OnHiatus: 'On Hiatus',
    STUB: 'STUB',
    Inactive: 'Inactive',
  };
  // Copied from LNReader src/lib/utils.ts (isUrlAbsolute).
  var isUrlAbsolute = function (url) {
    if (url) {
      if (url.indexOf('//') === 0) return true;
      if (url.indexOf('://') === -1) return false;
      if (url.indexOf('.') === -1) return false;
      if (url.indexOf('/') === -1) return false;
      if (url.indexOf(':') > url.indexOf('/')) return false;
      if (url.indexOf('://') < url.indexOf('.')) return true;
    }
    return false;
  };
  g.__hostRegister('@libs/filterInputs', { FilterTypes: FilterTypes });
  g.__hostRegister('@/types/filters', { FilterTypes: FilterTypes });
  g.__hostRegister('@libs/novelStatus', { NovelStatus: NovelStatus });
  g.__hostRegister('@/types/constants', { NovelStatus: NovelStatus });
  g.__hostRegister('@libs/isAbsoluteUrl', { isUrlAbsolute: isUrlAbsolute });
  g.__hostRegister('@/lib/utils', { isUrlAbsolute: isUrlAbsolute });
  g.__hostRegister('@/types/plugin', {});

  // ── @libs/pluginError ─────────────────────────────────────────────────────
  // Port of LNReader's plugin-error helpers (src/lib/pluginError.ts in the
  // plugin repository). Plugins import these at load time; without this module
  // every current v3 plugin fails before any of its methods can run.
  var PluginError = {
    Captcha: 'Captcha error, please open in webview',
    Cloudflare: 'Cloudflare is blocking requests. Try again later.',
    RateLimited: 'Too many requests (429). Please try again later.',
    NotFound: 'Content not found (404), it may have been removed from this source.',
    NovelNotFound: 'Novel not found (404), it may have been removed from this source.',
    ChapterNotFound: 'Chapter not found (404), it may have been removed from this source.',
    AuthRequired: 'Authentication required. Please log in via WebView.',
    EmptyContent: 'No readable content was found.',
    InvalidResponse: 'Invalid response from source.',
    NetworkError: 'Could not reach site, please try to open in webview.',
  };
  var PLUGIN_ERROR_CODES = [];
  for (var pluginErrorKey in PluginError) {
    if (Object.prototype.hasOwnProperty.call(PluginError, pluginErrorKey)) {
      PLUGIN_ERROR_CODES.push(PluginError[pluginErrorKey]);
    }
  }
  var STATUS_TO_CODE = {
    401: PluginError.AuthRequired,
    403: PluginError.Cloudflare,
    404: PluginError.NotFound,
    429: PluginError.RateLimited,
    503: PluginError.Cloudflare,
  };
  var CHALLENGE_TITLES = [
    'bot verification',
    'you are being redirected...',
    'un instant...',
    'one moment...',
    'just a moment...',
    'redirecting...',
    'attention required! | cloudflare',
  ];
  var APP_STORE_URL_REGEX =
    /^https?:\/\/(?:play\.google\.com|apps\.apple\.com)(?:[/?#]|$)/i;

  function isAppStoreRedirect(url) {
    return Boolean(url && APP_STORE_URL_REGEX.test(url));
  }
  function getHostnameBase(url) {
    var match = String(url).match(/^https?:\/\/([^/?#]+)/i);
    var host = (match ? match[1] : '').toLowerCase().replace(/^www\./, '');
    if (!host) return '';
    var parts = host.split('.');
    if (parts.length > 1) parts.pop();
    return parts.join('.');
  }
  function createPluginError(code, options) {
    var opts = options || {};
    var error = new Error(opts.message || code);
    error.name = 'PluginError';
    error.code = code;
    if (opts.status !== undefined) error.status = opts.status;
    if (opts.url) error.url = opts.url;
    return error;
  }
  function httpError(status, message, url) {
    var code = STATUS_TO_CODE[status] || PluginError.NetworkError;
    var fallbackMessage =
      code === PluginError.NetworkError && status
        ? 'Could not reach site (' + status + '), please try to open in webview.'
        : code;
    return createPluginError(code, {
      status: status,
      message: message || fallbackMessage,
      url: url,
    });
  }
  function checkResponse(response, options) {
    var opts = options || {};
    if (response.ok || (opts.search && response.status === 404)) return response;
    if (response.status === 404 && opts.notFoundCode) {
      throw createPluginError(opts.notFoundCode, {
        status: response.status,
        message: opts.message,
        url: response.url || undefined,
      });
    }
    throw httpError(response.status, opts.message, response.url || undefined);
  }
  function isChallengeHtml(html, requestUrl, responseUrl) {
    if (isAppStoreRedirect(responseUrl)) return false;
    if (requestUrl && responseUrl) {
      var reqHost = getHostnameBase(requestUrl);
      var resHost = getHostnameBase(responseUrl);
      if (reqHost && resHost && reqHost !== resHost) return true;
    }
    var titleMatch = String(html || '').match(/<title[^>]*>([^<]*)<\/title>/i);
    var title = titleMatch ? titleMatch[1].trim().toLowerCase() : '';
    if (!title) return false;
    return CHALLENGE_TITLES.indexOf(title) !== -1 || /\bcloudflare\b/i.test(title);
  }
  function assertNoChallenge(html, requestUrl, responseUrl, message) {
    if (isAppStoreRedirect(responseUrl)) {
      throw createPluginError(PluginError.InvalidResponse, {
        message:
          message ||
          'Site redirected to an app store; content is unavailable on the web.',
        url: responseUrl,
      });
    }
    if (isChallengeHtml(html, requestUrl, responseUrl)) {
      throw createPluginError(PluginError.Captcha, {
        status: 403,
        message: message,
        url: responseUrl || requestUrl,
      });
    }
  }
  function isPluginError(error) {
    if (!(error instanceof Error)) return false;
    return typeof error.code === 'string' &&
      PLUGIN_ERROR_CODES.indexOf(error.code) !== -1;
  }
  var pluginErrorModule = {
    PluginError: PluginError,
    createPluginError: createPluginError,
    httpError: httpError,
    checkResponse: checkResponse,
    isChallengeHtml: isChallengeHtml,
    assertNoChallenge: assertNoChallenge,
    isPluginError: isPluginError,
  };
  g.__hostRegister('@libs/pluginError', pluginErrorModule);
  g.__hostRegister('@/lib/pluginError', pluginErrorModule);

  // @libs/utils in LNReader exposes noble-ciphers' UTF-8 helpers to plugins
  // that decrypt API payloads with @libs/aes. QuickJS provides TextEncoder /
  // TextDecoder, which cover the same conversions.
  var utf8ToBytes = function (input) {
    return new TextEncoder().encode(String(input == null ? '' : input));
  };
  var bytesToUtf8 = function (bytes) {
    var view = bytes instanceof Uint8Array
      ? bytes
      : new Uint8Array(bytes.buffer || bytes, bytes.byteOffset || 0, bytes.byteLength);
    return new TextDecoder().decode(view);
  };
  var utilsModule = {
    isUrlAbsolute: isUrlAbsolute,
    utf8ToBytes: utf8ToBytes,
    bytesToUtf8: bytesToUtf8,
  };
  g.__hostRegister('@libs/utils', utilsModule);

  // The `urlencode` package LNReader exposes. The hosted plugins use the
  // UTF-8 form; a named non-UTF-8 charset still goes through the native
  // decoder for decode(), while encode() falls back to UTF-8 bytes.
  var urlencodeModule = {
    encode: function (value, charset) {
      return encodeURIComponent(String(value == null ? '' : value));
    },
    decode: function (value, charset) {
      var text = String(value == null ? '' : value);
      if (!charset || /^utf-?8$/i.test(String(charset))) {
        return decodeURIComponent(text);
      }
      var bytes = [];
      for (var i = 0; i < text.length;) {
        if (text.charAt(i) === '%') {
          bytes.push(parseInt(text.substring(i + 1, i + 3), 16) || 0);
          i += 3;
        } else {
          bytes.push(text.charCodeAt(i) & 0xff);
          i += 1;
        }
      }
      var binary = '';
      for (var j = 0; j < bytes.length; j++) {
        binary += String.fromCharCode(bytes[j]);
      }
      return g.__native_decode(btoa(binary), charset);
    },
  };
  g.__hostRegister('urlencode', urlencodeModule);

  // Deprecated in current LNReader, retained for older bundles.
  g.__hostRegister('@libs/defaultCover', {
    defaultCover:
      'https://github.com/lnreader/lnreader-plugins/blob/master/public/static/coverNotAvailable.webp?raw=true',
  });

  // ── entry points used by JsPluginRuntime.kt ──────────────────────────────
  g.__lnLoad = function (code) {
    var module = { exports: {} };
    var factory = (0, eval)('(function (module, exports, require) {\n' + code + '\n})');
    factory(module, module.exports, g.__hostRequire);
    var exported = module.exports;
    var plugin = exported && exported.default ? exported.default : exported;
    if (typeof plugin === 'function') plugin = new plugin();
    if (!plugin || typeof plugin !== 'object') {
      throw new Error('LNReader plugin does not export an object');
    }
    g.__lnPlugin = plugin;
    return JSON.stringify({
      id: plugin.id === undefined ? null : plugin.id,
      name: plugin.name === undefined ? null : plugin.name,
      site: plugin.site === undefined ? null : plugin.site,
      version: plugin.version === undefined ? null : plugin.version,
      filters: plugin.filters === undefined ? null : plugin.filters,
      hasSearch: typeof plugin.searchNovels === 'function',
      hasPages: typeof plugin.parsePage === 'function',
      // Headers LNReader sends with the plugin's images (covers, chapter pictures). Sites often
      // refuse images without the site as Referer, so the app must send these too.
      imageHeaders: plugin.imageRequestInit && plugin.imageRequestInit.headers
        ? plugin.imageRequestInit.headers
        : null,
    });
  };

  g.__lnDispatch = async function (method, argsJson) {
    var plugin = g.__lnPlugin;
    if (!plugin) throw new Error('LNReader plugin is not loaded');
    var fn = plugin[method];
    if (typeof fn !== 'function') throw new Error('Plugin does not implement ' + method + '()');
    var args = JSON.parse(argsJson);
    var result = await fn.apply(plugin, args);
    return result === undefined ? 'null' : JSON.stringify(result);
  };
})(globalThis);
