/*
 * Dreamora JS host, part 3: the Nuvio provider contract.
 *
 * Nuvio providers are CommonJS modules (`module.exports = { getStreams }`)
 * that the app calls with (tmdbId, mediaType, season, episode) and that
 * return stream objects {name/title, url, quality, headers, ...}. They use
 * the global fetch plus require('axios'), require('cheerio-without-node-native'),
 * require('crypto-js') and occasionally require('url') / require('ws').
 * cheerio/crypto-js are registered by host-common.js; this file adds the
 * axios/url/ws shims and the loader entry points JsPluginRuntime.kt calls:
 *
 *   __nvLoad(code)          -> JSON {hasSettings}
 *   __nvDispatch(argsJson)  -> Promise<JSON text of the streams array>
 */
(function (g) {
  'use strict';

  g.__hostRegister('url', { URL: g.URL, URLSearchParams: g.URLSearchParams });

  function WebSocketUnavailable() {
    throw new Error('WebSocket is not available in the Dreamora JS runtime');
  }
  g.__hostRegister('ws', WebSocketUnavailable);

  // ── axios over the host fetch ─────────────────────────────────────────────
  function headersToPlain(headers) {
    if (!headers) return {};
    if (typeof headers.toObject === 'function') return headers.toObject();
    var out = {};
    var keys = Object.keys(headers);
    for (var i = 0; i < keys.length; i++) {
      var v = headers[keys[i]];
      if (v !== undefined && v !== null) out[keys[i]] = String(v);
    }
    return out;
  }

  function hasHeader(headers, name) {
    var lower = name.toLowerCase();
    return Object.keys(headers).some(function (k) { return k.toLowerCase() === lower; });
  }

  function axiosRequest(config) {
    var method = String(config.method || 'get').toLowerCase();
    var url = String(config.url || '');
    if (config.params) {
      var params = new URLSearchParams();
      Object.keys(config.params).forEach(function (key) {
        var value = config.params[key];
        if (Array.isArray(value)) {
          value.forEach(function (item) { params.append(key, String(item)); });
        } else if (value !== undefined && value !== null) {
          params.append(key, String(value));
        }
      });
      var qs = params.toString();
      if (qs) url += (url.indexOf('?') === -1 ? '?' : '&') + qs;
    }
    var headers = headersToPlain(config.headers);
    var body = config.data;
    if (body !== undefined && body !== null && typeof body !== 'string' &&
        !(typeof FormData !== 'undefined' && body instanceof FormData) &&
        !(body instanceof URLSearchParams)) {
      body = JSON.stringify(body);
      if (!hasHeader(headers, 'Content-Type')) headers['Content-Type'] = 'application/json';
    }
    return g.fetch(url, { method: method.toUpperCase(), headers: headers, body: body })
      .then(function (res) {
        var response = {
          data: undefined,
          status: res.status,
          statusText: res.statusText || '',
          headers: headersToPlain(res.headers),
          config: config,
          request: res,
        };
        var responseType = config.responseType || 'json';
        var parsed;
        if (responseType === 'text' || responseType === 'blob') {
          parsed = res.text();
        } else if (responseType === 'arraybuffer') {
          parsed = res.arrayBuffer();
        } else {
          parsed = res.text().then(function (text) {
            try { return JSON.parse(text); } catch (e) { return text; }
          });
        }
        return parsed.then(function (data) {
          response.data = data;
          var validate = config.validateStatus || function (status) {
            return status >= 200 && status < 300;
          };
          if (!validate(res.status)) {
            var error = new Error('Request failed with status code ' + res.status);
            error.response = response;
            error.config = config;
            error.isAxiosError = true;
            throw error;
          }
          return response;
        });
      })
      .catch(function (err) {
        if (err && (err.response || err.config)) throw err;
        var wrapped = err instanceof Error ? err : new Error(String(err));
        wrapped.config = config;
        wrapped.isAxiosError = true;
        throw wrapped;
      });
  }

  function mergeConfig(defaults, config) {
    var out = {};
    var base = defaults || {};
    Object.keys(base).forEach(function (k) { out[k] = base[k]; });
    var next = config || {};
    Object.keys(next).forEach(function (k) { out[k] = next[k]; });
    out.headers = Object.assign({}, base.headers || {}, next.headers || {});
    return out;
  }

  function axios(configOrUrl, maybeConfig) {
    var config = typeof configOrUrl === 'string'
      ? Object.assign({}, maybeConfig || {}, { url: configOrUrl })
      : (configOrUrl || {});
    if (!config.method) config.method = 'get';
    return axiosRequest(config);
  }
  ['get', 'delete', 'head', 'options'].forEach(function (method) {
    axios[method] = function (url, config) {
      return axiosRequest(mergeConfig(config, { url: url, method: method }));
    };
  });
  ['post', 'put', 'patch'].forEach(function (method) {
    axios[method] = function (url, data, config) {
      return axiosRequest(mergeConfig(config, { url: url, method: method, data: data }));
    };
  });
  axios.request = axios;
  axios.all = function (promises) { return Promise.all(promises); };
  axios.spread = function (fn) {
    return function (arr) { return fn.apply(null, arr); };
  };
  axios.isAxiosError = function (value) { return Boolean(value && value.isAxiosError); };
  axios.create = function (defaults) {
    var base = defaults || {};
    function instance(configOrUrl, maybeConfig) {
      var config = typeof configOrUrl === 'string'
        ? mergeConfig(base, Object.assign({}, maybeConfig || {}, { url: configOrUrl }))
        : mergeConfig(base, configOrUrl || {});
      return axiosRequest(config);
    }
    ['get', 'delete', 'head', 'options'].forEach(function (method) {
      instance[method] = function (url, config) {
        return axiosRequest(mergeConfig(base, mergeConfig(config, { url: url, method: method })));
      };
    });
    ['post', 'put', 'patch'].forEach(function (method) {
      instance[method] = function (url, data, config) {
        return axiosRequest(mergeConfig(base, mergeConfig(config, { url: url, method: method, data: data })));
      };
    });
    instance.request = instance;
    instance.defaults = base;
    return instance;
  };
  g.__hostRegister('axios', axios);

  // ── entry points used by JsPluginRuntime.kt ───────────────────────────────
  g.__nvLoad = function (code) {
    var module = { exports: {} };
    var factory = (0, eval)('(function (module, exports, require) {\n' + code + '\n})');
    factory(module, module.exports, g.__hostRequire);
    var exported = module.exports;
    var provider = exported && typeof exported === 'object' ? exported : {};
    var getStreams = provider.getStreams ||
      (provider.default && provider.default.getStreams) ||
      (typeof exported === 'function' ? exported.getStreams : null);
    if (typeof getStreams !== 'function') {
      throw new Error('Nuvio provider does not export getStreams()');
    }
    g.__nvGetStreams = getStreams;
    return JSON.stringify({
      hasSettings: typeof provider.onSettings === 'function',
    });
  };

  g.__nvDispatch = async function (argsJson) {
    var getStreams = g.__nvGetStreams;
    if (!getStreams) throw new Error('Nuvio provider is not loaded');
    var args = JSON.parse(argsJson);
    var result = await getStreams(args[0], args[1], args[2], args[3]);
    return result === undefined || result === null ? '[]' : JSON.stringify(result);
  };
})(globalThis);
