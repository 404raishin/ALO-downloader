/*
 * Runs in ALO's hidden browser on an Instagram or Threads profile, story or highlight, before the
 * page's own scripts. Remembers the posts in the data the page loads for itself; it asks for
 * nothing more, except once for a story, which the page only loads after a tap.
 * Checked by tools/tests/profile-list.test.mjs.
 */
(function () {
  if (window.__aloList || window !== window.top) return;
  var S = window.__aloList = {posts: [], byKey: {}, next: {}, status: 0, message: ''};
  var MEDIA = /image_versions2|video_versions|carousel_media|display_url/;
  var REFUSED = /checkpoint_required|challenge_required|login_required|feedback_required|wait a few minutes/;

  function area(c) { return (c.width || 0) * (c.height || 0); }
  function file(m) {
    var pics = ((m.image_versions2 || {}).candidates || []).slice().sort(function (a, b) { return area(b) - area(a); });
    var clip = (m.video_versions || []).slice().sort(function (a, b) { return area(b) - area(a); })[0];
    var big = pics[0] || {};
    // The smallest one that still fills a tile.
    var small = pics.filter(function (c) { return (c.width || 0) >= 240; }).pop() || big;
    var video = !!clip || m.media_type === 2;
    var shown = video ? clip || {} : big;
    return {u: shown.url || '', t: small.url || '', vid: video, w: shown.width || big.width || 0, h: shown.height || big.height || 0};
  }
  // The older shape of the same data.
  function oldFile(m) {
    var d = m.dimensions || {};
    return {u: (m.is_video ? m.video_url : m.display_url) || '', t: m.thumbnail_src || m.display_url || '', vid: !!m.is_video, w: d.width || 0, h: d.height || 0};
  }
  function name(u) { return ((u || {}).username || '').toLowerCase(); }

  function add(p) {
    p.files = p.files.filter(function (f) { return f.u || f.t; });
    if (!p.k || !p.files.length) return;
    var old = S.byKey[p.k];
    if (old) {
      if (!old.full && p.full && !old.given) { p.given = false; S.posts[S.posts.indexOf(old)] = p; S.byKey[p.k] = p; }
      return;
    }
    S.byKey[p.k] = p;
    S.posts.push(p);
    S.status = 0;
    S.message = '';
  }
  function media(o, ctx) {
    var list = o.carousel_media && o.carousel_media.length ? o.carousel_media : [o];
    var pk = String(o.pk || o.id || '').split('_')[0];
    var code = o.code || '';
    add({
      k: ctx.src === 'story' ? 's' + pk : code || pk, code: code, pk: pk, src: ctx.src,
      user: (o.user || {}).username || (o.owner || {}).username || ctx.user || '',
      co: (o.coauthor_producers || []).map(name), cap: String((o.caption || {}).text || '').slice(0, 200),
      full: !(o.media_type === 8 && !(o.carousel_media || []).length), files: list.map(file)
    });
  }
  function oldMedia(o, ctx) {
    var kids = ((o.edge_sidecar_to_children || {}).edges || []).map(function (e) { return e.node || {}; });
    add({
      k: o.shortcode, code: o.shortcode, pk: String(o.id || ''), src: ctx.src, user: (o.owner || {}).username || ctx.user || '', co: [],
      cap: String(((((o.edge_media_to_caption || {}).edges || [])[0] || {}).node || {}).text || '').slice(0, 200),
      full: o.__typename !== 'GraphSidecar' || kids.length > 0, files: (kids.length ? kids : [o]).map(oldFile)
    });
  }
  function source(key, now) {
    if (/usertags|to_user_photos_of/.test(key)) return 'tagged';
    if (/clips.*(user|connection)/.test(key)) return 'clips';
    if (/reels_media|^reels$/.test(key)) return 'story';
    if (/suggest|discover|chaining|related|explore|recommend/i.test(key)) return 'other';
    return now;
  }
  function walk(o, ctx, depth) {
    if (!o || typeof o !== 'object' || depth > 60) return;
    if (Array.isArray(o)) { o.forEach(function (x) { walk(x, ctx, depth + 1); }); return; }
    if ((o.image_versions2 || o.video_versions || o.carousel_media) && (o.code || o.pk || o.id)) { media(o, ctx); return; }
    if (o.shortcode && o.display_url) { oldMedia(o, ctx); return; }
    if (Array.isArray(o.items) && name(o.user)) ctx = {src: ctx.src, user: o.user.username};
    for (var k in o) walk(o[k], {src: source(k, ctx.src), user: ctx.user}, depth + 1);
    if (Array.isArray(o.edges) && o.page_info && 'has_next_page' in o.page_info && JSON.stringify(o.edges).search(MEDIA) >= 0) {
      S.next[ctx.src] = !!o.page_info.has_next_page;
    }
  }
  function hint(url) {
    if (/\/usertags\//.test(url)) return 'tagged';
    if (/\/clips\/user/.test(url)) return 'clips';
    if (/reels_media/.test(url)) return 'story';
    return '';
  }
  function read(text, ctx) {
    var t = text.replace(/^for \(;;\);/, '');
    try { walk(JSON.parse(t), ctx, 0); return; } catch (e) {}
    // Streamed answers hold one JSON value per line.
    t.split('\n').forEach(function (line) {
      if (line.charAt(0) === '{') try { walk(JSON.parse(line), ctx, 0); } catch (e) {}
    });
  }
  function seen(text, status, url) {
    if (typeof text !== 'string') return;
    var refused = REFUSED.exec(text);
    if (status === 401 || status === 403 || status === 429 || (refused && (status >= 400 || /"status"\s*:\s*"fail"/.test(text)))) {
      S.status = status;
      S.message = refused ? refused[0] : '';
      return;
    }
    if (MEDIA.test(text)) read(text, {src: hint(url), user: ''});
  }
  function wanted(url) { return /\/graphql|\/api\/v1\/(feed|users|clips|usertags|highlights)\/|^data:application\/json/.test(url); }

  var fetch0 = window.fetch;
  if (fetch0) window.fetch = function (input) {
    var url = String((input && input.url) || input || '');
    var answer = fetch0.apply(this, arguments);
    if (wanted(url)) answer.then(function (r) { r.clone().text().then(function (t) { seen(t, r.status, url); }, function () {}); }, function () {});
    return answer;
  };
  var X = window.XMLHttpRequest && window.XMLHttpRequest.prototype;
  if (X) {
    var open0 = X.open;
    X.open = function (method, url) {
      var u = String(url);
      if (wanted(u)) this.addEventListener('load', function () {
        try { seen(this.responseType === 'json' ? JSON.stringify(this.response) : this.responseText, this.status, u); } catch (e) {}
      });
      return open0.apply(this, arguments);
    };
  }

  function embedded() {
    document.querySelectorAll('script[type="application/json"]').forEach(function (s) {
      if (s.__alo) return;
      s.__alo = true;
      if (MEDIA.test(s.textContent)) read(s.textContent, {src: '', user: ''});
    });
  }
  // Last resort when the data has a shape ALO does not know: the pictures the grid shows.
  function fromLinks() {
    document.querySelectorAll('a[href]').forEach(function (a) {
      var m = /^\/(?:([^\/]+)\/)?(p|reel)\/([A-Za-z0-9_-]{5,})\/?$/.exec(a.pathname || ''), img = a.querySelector('img');
      if (!m || !img || !(img.currentSrc || img.src)) return;
      var src = img.currentSrc || img.src;
      add({k: m[3], code: m[3], pk: '', src: m[2] === 'reel' ? 'clips' : '', user: m[1] || '', co: [], cap: '', full: false,
        files: [{u: '', t: src, vid: m[2] === 'reel', w: 0, h: 0}]});
    });
  }
  function askStory(ask) {
    var id = ask.kind === 'HIGHLIGHT' ? (/\/highlights\/(\d+)/.exec(location.pathname) || [])[1] : '';
    if (id) id = 'highlight:' + id;
    if (!id && ask.user) {
      // The page's data names the owner; the order of the two fields varies.
      var u = ask.user.replace(/\./g, '\\.');
      var html = Array.prototype.map.call(document.querySelectorAll('script[type="application/json"]'), function (s) { return s.textContent; }).join('\n');
      var m = new RegExp('"(?:pk|id)":"(\\d+)"[^{}]{0,400}"username":"' + u + '"', 'i').exec(html);
      if (!m) m = new RegExp('"username":"' + u + '"[^{}]{0,400}"(?:pk|id)":"(\\d+)"', 'i').exec(html);
      id = m ? m[1] : '';
    }
    if (!id) return;
    S.asked = true;
    var csrf = /(?:^|;\s*)csrftoken=([^;]+)/.exec(document.cookie);
    window.fetch('/api/v1/feed/reels_media/?reel_ids=' + encodeURIComponent(id), {credentials: 'include', headers: {
      'X-IG-App-ID': '936619743392459', 'X-CSRFToken': csrf ? csrf[1] : '', 'X-Requested-With': 'XMLHttpRequest'
    }}).catch(function () {});
  }

  function fits(p, ask) {
    var own = !ask.user || !p.user || p.user.toLowerCase() === ask.user || p.co.indexOf(ask.user) >= 0;
    switch (ask.kind) {
      case 'STORY': return p.src === 'story' && own && (!ask.item || p.pk === ask.item);
      case 'HIGHLIGHT': return p.src === 'story';
      case 'TAGGED': return p.src === 'tagged';
      case 'REELS': return own && (p.src === 'clips' || (p.src === '' && p.files.length === 1 && p.files[0].vid));
      default: return own && (p.src === '' || p.src === 'clips');
    }
  }
  /** Up to ask.max posts not handed over yet, those in ask.skip left out, and how the page stands. */
  S.take = function (ask) {
    embedded();
    if (ask.links) fromLinks();
    if (ask.story && !S.asked && !S.posts.length) askStory(ask);
    var skip = {}, out = [], size = 0, left = 0;
    (ask.skip || []).forEach(function (k) { skip[k] = true; });
    S.posts.forEach(function (p) {
      if (p.given || skip[p.k] || !fits(p, ask)) return;
      var length = JSON.stringify(p).length;
      // The answer crosses to the app's process, which takes less than 1 MB at a time.
      if (out.length >= ask.max || (out.length && size + length > 150000)) { left++; return; }
      p.given = true;
      size += length;
      out.push(p);
    });
    var src = ask.kind === 'TAGGED' ? 'tagged' : ask.kind === 'REELS' ? 'clips' : '';
    var el = document.scrollingElement || document.documentElement;
    return JSON.stringify({
      href: location.href, posts: out, left: left, next: src in S.next ? S.next[src] : null, seen: S.posts.length,
      bottom: el.scrollTop + window.innerHeight >= el.scrollHeight - 80, status: S.status, message: S.message
    });
  };
  S.scroll = function (screens) {
    var el = document.scrollingElement || document.documentElement;
    if (el.scrollHeight > window.innerHeight + 80) {
      window.scrollBy({top: window.innerHeight * screens, behavior: 'smooth'});
    } else {
      // Some layouts scroll a box inside the page instead.
      var links = document.querySelectorAll('a[href*="/p/"],a[href*="/reel/"],a[href*="/post/"]');
      if (links.length) links[links.length - 1].scrollIntoView({behavior: 'smooth'});
    }
    return true;
  };
})();
