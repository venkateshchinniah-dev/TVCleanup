(function () {
    'use strict';
    if (window.__cleanTubeLoaded) return;
    window.__cleanTubeLoaded = true;

    // -------------------------------------------------------------------------
    // 0. Block AV1 (av01) and 10-bit VP9 Profile 2 / HDR (vp09.02, PQ/HLG) so
    //    both TVs decode smooth hardware 8-bit SDR 1080p (vp09.00 / avc1)
    //    instead of falling back to 720p on HDR uploads.
    // -------------------------------------------------------------------------
    const BLOCKED_CODEC_RE = /av01|av1|vp09\.02|vp9\.2|smpte2084|arib-std-b67/i;
    try {
        if (window.MediaSource && typeof MediaSource.isTypeSupported === 'function') {
            const origIsType = MediaSource.isTypeSupported.bind(MediaSource);
            MediaSource.isTypeSupported = function (type) {
                if (typeof type === 'string' && BLOCKED_CODEC_RE.test(type)) {
                    return false;
                }
                return origIsType(type);
            };
        }
    } catch (e) {}
    try {
        const origCanPlay = HTMLMediaElement.prototype.canPlayType;
        if (typeof origCanPlay === 'function') {
            HTMLMediaElement.prototype.canPlayType = function (type) {
                if (typeof type === 'string' && BLOCKED_CODEC_RE.test(type)) {
                    return '';
                }
                return origCanPlay.call(this, type);
            };
        }
    } catch (e) {}
    try {
        if (navigator.mediaCapabilities && typeof navigator.mediaCapabilities.decodingInfo === 'function') {
            const origDecInfo = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
            navigator.mediaCapabilities.decodingInfo = function (cfg) {
                const ct = cfg && cfg.video && cfg.video.contentType;
                if (typeof ct === 'string' && BLOCKED_CODEC_RE.test(ct)) {
                    return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
                }
                return origDecInfo(cfg);
            };
        }
    } catch (e) {}

    // -------------------------------------------------------------------------
    // 0a. Advertise 1920x1080 @ dpr=2 SDR capability so YouTube TV always
    //     exposes 1080p in the Quality menu on BOTH 720p (Mi 32") & 1080p TVs
    //     without changing CSS layout / UI size.
    // -------------------------------------------------------------------------
    try {
        const fakeScreen = { width: 1920, height: 1080, availWidth: 1920, availHeight: 1080 };
        for (const k of Object.keys(fakeScreen)) {
            const v = fakeScreen[k];
            try {
                Object.defineProperty(window.screen, k, { get: () => v, configurable: true });
            } catch (e) {}
        }
        // On 720p panels (e.g. Mi 32" @ dpr 1.33), 980 * 1.33 = 1305px < 1920px makes YouTube
        // cap the Quality menu at 720p. Reporting dpr >= 2.0 (980 * 2 = 1960px) unlocks 1080p.
        if ((window.devicePixelRatio || 1) < 2) {
            try {
                Object.defineProperty(window, 'devicePixelRatio', { get: () => 2, configurable: true });
            } catch (e) {}
        }
        // Tell YouTube TV the panel is SDR so HDR uploads serve crisp 1080p SDR instead of 720p
        if (typeof window.matchMedia === 'function') {
            const origMM = window.matchMedia.bind(window);
            window.matchMedia = function (q) {
                if (typeof q === 'string' && /dynamic-range\s*:\s*high|color-gamut\s*:\s*(rec2020|p3)/i.test(q)) {
                    return {
                        matches: false, media: q, onchange: null,
                        addListener: () => {}, removeListener: () => {},
                        addEventListener: () => {}, removeEventListener: () => {},
                        dispatchEvent: () => false
                    };
                }
                return origMM(q);
            };
        }
    } catch (e) {}

    // -------------------------------------------------------------------------
    // 0b. Default YouTube TV player quality to 1080p (falls back to 720p if unavailable)
    // -------------------------------------------------------------------------
    try {
        const exp = Date.now() + 365 * 24 * 60 * 60 * 1000;
        const qual = JSON.stringify({
            data: JSON.stringify({ quality: 1080, previousQuality: 1080 }),
            expiration: exp,
            creation: Date.now()
        });
        window.localStorage.setItem('yt-player-quality', qual);
    } catch (e) {}

    // -------------------------------------------------------------------------
    // 0c. Suppress YouTube TV's "Who's watching?" / account picker flag on startup
    // -------------------------------------------------------------------------
    function patchEnvFlags(env) {
        try {
            if (!env || typeof env !== 'object') return;
            if (env.flags && typeof env.flags === 'object') {
                if (env.flags.whos_watching_enabled !== false) {
                    env.flags.whos_watching_enabled = false;
                }
            }
        } catch (e) {}
    }
    try {
        let ctEnvRef = window.environment;
        if (ctEnvRef) patchEnvFlags(ctEnvRef);
        Object.defineProperty(window, 'environment', {
            configurable: true,
            enumerable: true,
            get: function () { return ctEnvRef; },
            set: function (val) {
                ctEnvRef = val;
                patchEnvFlags(ctEnvRef);
                if (ctEnvRef && typeof ctEnvRef === 'object' && !ctEnvRef.__ctFlagsHooked) {
                    try {
                        let ctFlagsRef = ctEnvRef.flags;
                        Object.defineProperty(ctEnvRef, 'flags', {
                            configurable: true,
                            enumerable: true,
                            get: function () { return ctFlagsRef; },
                            set: function (fv) {
                                ctFlagsRef = fv;
                                patchEnvFlags(ctEnvRef);
                            }
                        });
                        ctEnvRef.__ctFlagsHooked = true;
                    } catch (e) {}
                }
            }
        });
    } catch (e) {}

    function patchYtCfg() {
        try {
            const cfg = window.ytcfg;
            if (!cfg) return;
            const flags = (cfg.data_ && cfg.data_.EXPERIMENT_FLAGS)
                || (typeof cfg.get === 'function' && cfg.get('EXPERIMENT_FLAGS'));
            if (flags && typeof flags === 'object') {
                if (flags.whos_watching_enabled) flags.whos_watching_enabled = false;
            }
        } catch (e) {}
    }
    patchYtCfg();

    // -------------------------------------------------------------------------
    // 1. State for SponsorBlock & Shorts guard
    // -------------------------------------------------------------------------
    const state = {
        videoId: null,
        segments: [],
        lastSkipKey: null,
        lastSkipAt: 0,
        lastAdSkipAt: 0,
        mutedByAd: false,
        qualityAppliedFor: null,
        qualityRetries: 0
    };

    const CATEGORY_LABELS = {
        sponsor: 'Sponsor',
        selfpromo: 'Self-Promo',
        interaction: 'Interaction',
        intro: 'Intro',
        outro: 'Outro',
        music_offtopic: 'Non-Music'
    };

    const AD_KEYS = new Set([
        'adPlacements',
        'playerAds',
        'adSlots',
        'adBreakHeartbeatParams',
        'adBreakParams',
        'adSafetyReason',
        'adModule'
    ]);

    const AD_RENDERER_KEYS = new Set([
        'promotedSparklesWebRenderer',
        'promotedSparklesTextSearchRenderer',
        'promotedVideoRenderer',
        'compactPromotedVideoRenderer',
        'displayAdRenderer',
        'adSlotRenderer',
        'inFeedAdLayoutRenderer',
        'feedEntryAdRenderer',
        'bannerPromoRenderer',
        'tvMastheadRenderer',
        'statementBannerRenderer',
        'brandVideoSingletonRenderer',
        'mealbarPromoRenderer',
        'paidContentOverlayRenderer',
        'sparkleAdRenderer',
        'searchPyvRenderer',
        'carouselAdRenderer',
        'actionCompanionAdRenderer',
        'playerLegacyDesktopYpcOfferRenderer',
        'singleHeroMediaViewModel',
        'tvHeroBannerRenderer',
        'featuredOfferRenderer',
        'upsellDialogRenderer',
        'alertWithButtonRenderer',
        'tvAlertWithButtonRenderer'
    ]);

    const SHORTS_RENDERER_KEYS = new Set([
        'reelShelfRenderer',
        'shortsShelfRenderer',
        'ytlrShortsShelfRenderer',
        'shortsLockupViewModel',
        'shortsLockupViewModelV2',
        'shortsLockupViewModel-v2',
        'tvShortsLockupViewModel',
        'shortsLockupRenderer',
        'reelItemRenderer',
        'reelTileRenderer',
        'reelPlayerOverlayRenderer',
        'reelPlayerHeaderRenderer',
        'shortsPlayerOverlayRenderer',
        'shortsVideoRenderer',
        'reelWatchEndpoint'
    ]);

    const SHORTS_TITLE_RE = /^\s*(youtube\s+)?shorts\b|\bshorts\s*$/i;
    const SHORTS_HASHTAG_RE = /(?:^|\s)#shorts\b/i;

    function isShortsString(s) {
        if (typeof s !== 'string') return false;
        const l = s.toLowerCase();
        return l === 'feshorts' || l.indexOf('feshorts') !== -1 || l === 'shorts'
            || l.indexOf('/shorts/') !== -1 || l === '/shorts' || l.indexOf('/reel/') !== -1;
    }

    function isShortsIconType(val) {
        if (typeof val !== 'string') return false;
        const u = val.toUpperCase();
        return u.indexOf('SHORTS') !== -1 || u === 'REEL' || u.indexOf('REEL_') !== -1;
    }

    function hasShortsEndpoint(obj, depth) {
        if (!obj || typeof obj !== 'object' || (depth || 0) > 4) return false;
        const d = (depth || 0) + 1;
        if (obj.reelWatchEndpoint) return true;
        if (obj.browseEndpoint && isShortsString(obj.browseEndpoint.browseId)) return true;
        if (obj.commandMetadata && obj.commandMetadata.webCommandMetadata) {
            const url = obj.commandMetadata.webCommandMetadata.url;
            if (typeof url === 'string') {
                const ul = url.toLowerCase();
                if (ul.startsWith('/shorts') || ul.startsWith('/reel')) return true;
            }
        }
        if (obj.commandExecutorCommand && Array.isArray(obj.commandExecutorCommand.commands)) {
            for (let i = 0; i < obj.commandExecutorCommand.commands.length; i++) {
                if (hasShortsEndpoint(obj.commandExecutorCommand.commands[i], d)) return true;
            }
        }
        const nestedCmds = ['clickCommand', 'innertubeCommand', 'endpoint', 'navigationEndpoint', 'onSelectCommand', 'showMiniplayerCommand'];
        for (let i = 0; i < nestedCmds.length; i++) {
            const k = nestedCmds[i];
            if (obj[k] && typeof obj[k] === 'object' && hasShortsEndpoint(obj[k], d)) return true;
        }
        return false;
    }

    function extractSimpleText(val) {
        if (!val) return '';
        if (typeof val === 'string') return val;
        if (typeof val.simpleText === 'string') return val.simpleText;
        if (Array.isArray(val.runs)) {
            return val.runs.map(r => (r && r.text) ? r.text : '').join('');
        }
        if (typeof val.content === 'string') return val.content;
        return '';
    }

    function isPremiumPromoText(text) {
        if (!text) return false;
        const l = text.toLowerCase();
        if (l.indexOf('no longer fully supports youtube') !== -1 || l.indexOf('use a newer device') !== -1) {
            return true;
        }
        return (l.indexOf('youtube premium') !== -1 || l.indexOf('ad-free videos with premium') !== -1)
            && (l.indexOf('claim') !== -1 || l.indexOf('free trial') !== -1 || l.indexOf('months') !== -1 || l.indexOf('try ') !== -1);
    }

    function isShortsShelf(obj) {
        if (!obj || typeof obj !== 'object') return false;
        if (obj.reelShelfRenderer || obj.shortsShelfRenderer || obj.ytlrShortsShelfRenderer) return true;

        const checkTitle = (t) => {
            const txt = extractSimpleText(t).trim();
            return txt.length > 0 && SHORTS_TITLE_RE.test(txt);
        };
        const checkExactTitle = (t) => {
            const txt = extractSimpleText(t).trim().toLowerCase();
            return txt === 'shorts' || txt === 'youtube shorts' || txt === '#shorts';
        };

        const shelf = obj.shelfRenderer || obj.richShelfRenderer || obj.tvSurfaceContentRenderer;
        if (shelf && typeof shelf === 'object') {
            if (shelf.isShorts === true) return true;
            if (checkTitle(shelf.title)) return true;
            if (shelf.icon && isShortsIconType(shelf.icon.iconType)) return true;
            const sh = shelf.headerRenderer && shelf.headerRenderer.shelfHeaderRenderer;
            if (sh && typeof sh === 'object') {
                if (checkTitle(sh.title)) return true;
                if (sh.icon && isShortsIconType(sh.icon.iconType)) return true;
                if (sh.avatarLockup && (checkTitle(sh.avatarLockup.title) || (sh.avatarLockup.icon && isShortsIconType(sh.avatarLockup.icon.iconType)))) {
                    return true;
                }
            }
            const hdr = shelf.header && shelf.header.shelfHeaderRenderer;
            if (hdr && typeof hdr === 'object') {
                if (checkTitle(hdr.title)) return true;
                if (hdr.icon && isShortsIconType(hdr.icon.iconType)) return true;
            }
            if (shelf.endpoint && hasShortsEndpoint(shelf.endpoint)) return true;
        }

        if (obj.guideEntryRenderer && typeof obj.guideEntryRenderer === 'object') {
            const g = obj.guideEntryRenderer;
            if (hasShortsEndpoint(g.navigationEndpoint)
                || (g.icon && isShortsIconType(g.icon.iconType))
                || checkExactTitle(g.formattedTitle)
                || checkExactTitle(g.accessibility && g.accessibility.accessibilityData && g.accessibility.accessibilityData.label)) {
                return true;
            }
        }

        if (obj.pivotBarItemRenderer && typeof obj.pivotBarItemRenderer === 'object') {
            const p = obj.pivotBarItemRenderer;
            if (hasShortsEndpoint(p.navigationEndpoint)
                || (p.icon && isShortsIconType(p.icon.iconType))
                || checkExactTitle(p.title)) {
                return true;
            }
        }

        if (obj.tabRenderer && typeof obj.tabRenderer === 'object') {
            const t = obj.tabRenderer;
            if (hasShortsEndpoint(t.endpoint)
                || (t.icon && isShortsIconType(t.icon.iconType))
                || checkExactTitle(t.title)) {
                return true;
            }
        }

        if (obj.chipCloudChipRenderer && typeof obj.chipCloudChipRenderer === 'object') {
            if (checkExactTitle(obj.chipCloudChipRenderer.text)
                || hasShortsEndpoint(obj.chipCloudChipRenderer.navigationEndpoint)) {
                return true;
            }
        }

        return false;
    }

    function isShortsTile(sub, dropMicroClips) {
        if (!sub || typeof sub !== 'object') return false;
        if (sub.isShorts === true) return true;
        if (typeof sub.style === 'string' && sub.style.toUpperCase().indexOf('SHORTS') !== -1) return true;
        if (typeof sub.contentType === 'string' && sub.contentType.toUpperCase().indexOf('SHORTS') !== -1) return true;
        if (typeof sub.videoType === 'string' && sub.videoType.toUpperCase().indexOf('SHORTS') !== -1) return true;
        if (hasShortsEndpoint(sub.onSelectCommand) || hasShortsEndpoint(sub.navigationEndpoint)) return true;

        const hdr = sub.header && sub.header.tileHeaderRenderer;
        if (hdr && typeof hdr === 'object') {
            if (typeof hdr.style === 'string' && hdr.style.toUpperCase().indexOf('SHORTS') !== -1) return true;
            if (hasShortsEndpoint(hdr.onSelectCommand) || hasShortsEndpoint(hdr.navigationEndpoint)) return true;
        }

        // Check #shorts hashtag in title/headline metadata
        const titleCandidates = [
            sub.title,
            sub.headline,
            sub.metadata && sub.metadata.tileMetadataRenderer && sub.metadata.tileMetadataRenderer.title
        ];
        for (let i = 0; i < titleCandidates.length; i++) {
            const txt = extractSimpleText(titleCandidates[i]);
            if (txt && SHORTS_HASHTAG_RE.test(txt)) return true;
        }

        // Check overlays in sub AND header.tileHeaderRenderer
        const ovLists = [
            sub.overlays,
            sub.thumbnailOverlays,
            hdr && hdr.thumbnailOverlays
        ];
        for (let li = 0; li < ovLists.length; li++) {
            const list = ovLists[li];
            if (!Array.isArray(list)) continue;
            for (let oi = 0; oi < list.length; oi++) {
                const ov = list[oi];
                if (!ov || typeof ov !== 'object') continue;
                const ts = ov.thumbnailOverlayTimeStatusRenderer;
                if (ts) {
                    const st = (ts.style || '').toUpperCase();
                    const tTxt = extractSimpleText(ts.text).trim();
                    if (st === 'SHORTS' || tTxt.toLowerCase() === 'shorts') return true;
                    if (ts.icon && isShortsIconType(ts.icon.iconType)) return true;
                    if (dropMicroClips && st !== 'LIVE' && st !== 'UPCOMING' && isShortDurationText(tTxt)) {
                        return true;
                    }
                }
                const mb = ov.tileMetadataBadgeRenderer || ov.metadataBadgeRenderer;
                if (mb) {
                    const lbl = extractSimpleText(mb.label).trim().toLowerCase();
                    const st = (mb.style || '').toUpperCase();
                    if (lbl === 'shorts' || st.indexOf('SHORTS') !== -1) return true;
                    if (mb.icon && isShortsIconType(mb.icon.iconType)) return true;
                }
            }
        }

        // Check badges & metadata lines for SHORTS badge/icon
        try {
            if (Array.isArray(sub.badges)) {
                for (let i = 0; i < sub.badges.length; i++) {
                    const br = sub.badges[i] && sub.badges[i].metadataBadgeRenderer;
                    if (!br) continue;
                    const st = (br.style || '').toUpperCase();
                    const lbl = (br.label || '').toLowerCase();
                    if (st.indexOf('SHORTS') !== -1 || lbl === 'shorts' || (br.icon && isShortsIconType(br.icon.iconType))) {
                        return true;
                    }
                }
            }
            const lines = sub.metadata && sub.metadata.tileMetadataRenderer && sub.metadata.tileMetadataRenderer.lines;
            if (Array.isArray(lines)) {
                for (let i = 0; i < lines.length; i++) {
                    const items = lines[i] && lines[i].lineRenderer && lines[i].lineRenderer.items;
                    if (!Array.isArray(items)) continue;
                    for (let j = 0; j < items.length; j++) {
                        const br = items[j] && items[j].lineItemRenderer && items[j].lineItemRenderer.badge && items[j].lineItemRenderer.badge.metadataBadgeRenderer;
                        if (!br) continue;
                        const lbl = extractSimpleText(br.label).trim().toLowerCase();
                        const st = (br.style || '').toUpperCase();
                        if (lbl === 'shorts' || st.indexOf('SHORTS') !== -1 || (br.icon && isShortsIconType(br.icon.iconType))) {
                            return true;
                        }
                    }
                }
            }
        } catch (e) {}

        if (dropMicroClips && sub.lengthText && isShortDurationText(extractSimpleText(sub.lengthText))) {
            return true;
        }
        // Check accessibility label for explicit duration under 60s (e.g. "31 seconds") or "#shorts"
        if (dropMicroClips) {
            const a11yCandidates = [
                sub.accessibility && sub.accessibility.accessibilityData && sub.accessibility.accessibilityData.label,
                sub.header && sub.header.tileHeaderRenderer && sub.header.tileHeaderRenderer.accessibility && sub.header.tileHeaderRenderer.accessibility.accessibilityData && sub.header.tileHeaderRenderer.accessibility.accessibilityData.label,
                sub.metadata && sub.metadata.tileMetadataRenderer && sub.metadata.tileMetadataRenderer.accessibility && sub.metadata.tileMetadataRenderer.accessibility.accessibilityData && sub.metadata.tileMetadataRenderer.accessibility.accessibilityData.label
            ];
            for (let i = 0; i < a11yCandidates.length; i++) {
                const lbl = a11yCandidates[i];
                if (typeof lbl !== 'string' || !lbl) continue;
                if (SHORTS_HASHTAG_RE.test(lbl)) return true;
                const ll = lbl.toLowerCase();
                if (ll.indexOf('live') === -1 && ll.indexOf('upcoming') === -1
                    && ll.indexOf('minute') === -1 && ll.indexOf('hour') === -1
                    && /\b([1-5]?\d)\s+seconds?\b/i.test(lbl)) {
                    return true;
                }
            }
        }
        return false;
    }

    // Feed quality helpers: drop finished (>=85%), members-only, micro-clips (<=60s), and cross-shelf duplicates
    function isShortDurationText(text) {
        if (!text || typeof text !== 'string') return false;
        const m = text.trim().match(/^0?:([0-5]\d)$/);
        if (m) return true;
        const m2 = text.trim().match(/^(\d+):(\d{2})$/);
        if (m2) {
            const total = parseInt(m2[1], 10) * 60 + parseInt(m2[2], 10);
            return total > 0 && total <= 60;
        }
        return false;
    }

    function isLowQualityFeedItem(sub) {
        if (!sub || typeof sub !== 'object') return false;
        // Skip members-only locked videos
        try {
            if (Array.isArray(sub.badges)) {
                for (const b of sub.badges) {
                    const br = b && b.metadataBadgeRenderer;
                    if (!br) continue;
                    const style = (br.style || '').toUpperCase();
                    const label = (br.label || '').toLowerCase();
                    if (style.indexOf('MEMBERS_ONLY') !== -1 || label === 'members only') {
                        return true;
                    }
                }
            }
            if (sub.metadata && sub.metadata.tileMetadataRenderer && Array.isArray(sub.metadata.tileMetadataRenderer.lines)) {
                for (const ln of sub.metadata.tileMetadataRenderer.lines) {
                    const badges = ln && ln.lineRenderer && ln.lineRenderer.items;
                    if (Array.isArray(badges)) {
                        for (const it of badges) {
                            const lbl = extractSimpleText(it && it.lineItemRenderer && it.lineItemRenderer.badge && it.lineItemRenderer.badge.metadataBadgeRenderer && it.lineItemRenderer.badge.metadataBadgeRenderer.label).toLowerCase();
                            if (lbl === 'members only') return true;
                        }
                    }
                }
            }
        } catch (e) {}

        // Skip already-watched videos (>= 85% watched)
        const ovLists = [
            sub.overlays,
            sub.thumbnailOverlays,
            sub.header && sub.header.tileHeaderRenderer && sub.header.tileHeaderRenderer.thumbnailOverlays
        ];
        for (const list of ovLists) {
            if (!Array.isArray(list)) continue;
            for (const ov of list) {
                if (!ov) continue;
                const rp = ov.thumbnailOverlayResumePlaybackRenderer;
                if (rp && typeof rp.percentDurationWatched === 'number' && rp.percentDurationWatched >= 85) {
                    return true;
                }
            }
        }
        return false;
    }

    function extractVideoIdFromItem(item) {
        if (!item || typeof item !== 'object') return null;
        const sub = item.tileRenderer || item.videoRenderer || item.gridVideoRenderer
            || item.compactVideoRenderer || item.tvVideoRenderer;
        if (!sub || typeof sub !== 'object') return null;
        if (typeof sub.videoId === 'string' && sub.videoId.length === 11) return sub.videoId;
        if (typeof sub.contentId === 'string' && sub.contentId.length === 11) return sub.contentId;
        const ep = (sub.onSelectCommand && sub.onSelectCommand.watchEndpoint)
            || (sub.navigationEndpoint && sub.navigationEndpoint.watchEndpoint);
        if (ep && typeof ep.videoId === 'string' && ep.videoId.length === 11) return ep.videoId;
        return null;
    }

    function isShelfEmpty(item) {
        if (item.shelfRenderer && item.shelfRenderer.content) {
            const c = item.shelfRenderer.content;
            const lists = [
                c.horizontalListRenderer && c.horizontalListRenderer.items,
                c.gridRenderer && c.gridRenderer.items,
                c.verticalListRenderer && c.verticalListRenderer.items,
                c.expandedShelfContentsRenderer && c.expandedShelfContentsRenderer.items
            ];
            for (let i = 0; i < lists.length; i++) {
                if (Array.isArray(lists[i]) && lists[i].length === 0) return true;
            }
        }
        if (item.richShelfRenderer && Array.isArray(item.richShelfRenderer.contents) && item.richShelfRenderer.contents.length === 0) {
            return true;
        }
        return false;
    }

    function shouldDropItem(item, seenIds, filterFeed) {
        if (!item || typeof item !== 'object') return false;

        for (const k of Object.keys(item)) {
            if (AD_RENDERER_KEYS.has(k) || SHORTS_RENDERER_KEYS.has(k)) {
                return true;
            }
        }

        if (isShortsShelf(item)) return true;

        // Strip YouTube Premium / "ad-free" promotional masthead & hero cards
        const promoCandidate = item.mastheadRenderer || item.tvMastheadRenderer || item.feedEntryAdRenderer
            || item.statementBannerRenderer || item.bannerPromoRenderer || item.shelfRenderer;
        if (promoCandidate && typeof promoCandidate === 'object') {
            try {
                const raw = JSON.stringify(promoCandidate);
                if (raw.length < 6000 && isPremiumPromoText(raw)) {
                    return true;
                }
            } catch (e) {}
        }

        // Check direct navigation endpoints
        if (hasShortsEndpoint(item.navigationEndpoint) || hasShortsEndpoint(item.onSelectCommand)) {
            return true;
        }

        // Check nested common tile/lockup renderers used in YouTube TV
        const nestedKeys = [
            'tileRenderer', 'videoRenderer', 'gridVideoRenderer', 'compactVideoRenderer',
            'richItemRenderer', 'playlistVideoRenderer', 'tvVideoRenderer', 'shelfItemRenderer',
            'lockupViewModel'
        ];
        for (const nk of nestedKeys) {
            const sub = item[nk];
            if (sub && typeof sub === 'object') {
                if (isShortsTile(sub, !!filterFeed)) {
                    return true;
                }
                if (sub.content && typeof sub.content === 'object') {
                    if (shouldDropItem(sub.content, null, filterFeed)) return true;
                }
                // Filter low-signal items (already finished >=85%, members-only)
                if (seenIds && isLowQualityFeedItem(sub)) {
                    return true;
                }
            }
        }

        // De-duplicate the same video across Home / Recommended shelves so every card is fresh
        if (seenIds) {
            const vid = extractVideoIdFromItem(item);
            if (vid) {
                if (seenIds.has(vid)) return true;
                seenIds.add(vid);
            }
        }

        // Drop shelves left empty after stripping Shorts/low-quality items
        if (isShelfEmpty(item)) return true;

        return false;
    }

    function cleanObject(obj, depth, seenIds, filterFeed) {
        if (!obj || typeof obj !== 'object' || depth > 28) return obj;

        if (Array.isArray(obj)) {
            let write = 0;
            for (let i = 0; i < obj.length; i++) {
                const el = obj[i];
                if (el && typeof el === 'object') {
                    if (shouldDropItem(el, seenIds, filterFeed)) continue;
                    cleanObject(el, depth + 1, seenIds, filterFeed);
                    if (shouldDropItem(el, null, filterFeed)) continue;
                }
                obj[write++] = el;
            }
            obj.length = write;
            return obj;
        }

        // Capture active videoId from player response
        if (obj.videoDetails && typeof obj.videoDetails.videoId === 'string' && obj.videoDetails.videoId.length === 11) {
            setVideoId(obj.videoDetails.videoId);
        }

        for (const key of Object.keys(obj)) {
            if (AD_KEYS.has(key)) {
                delete obj[key];
                continue;
            }
            if (AD_RENDERER_KEYS.has(key) || SHORTS_RENDERER_KEYS.has(key)) {
                delete obj[key];
                continue;
            }
            const val = obj[key];
            if (val && typeof val === 'object') {
                cleanObject(val, depth + 1, seenIds, filterFeed);
            }
        }
        return obj;
    }

    function sanitizeJsonText(text) {
        if (typeof text !== 'string' || text.length < 20) return text;
        const lower = text.toLowerCase();
        const hasSignal = lower.indexOf('shorts') !== -1
            || lower.indexOf('reel') !== -1
            || text.indexOf('percentDurationWatched') !== -1
            || text.indexOf('MEMBERS_ONLY') !== -1
            || text.indexOf('watchEndpoint') !== -1
            || text.indexOf('adPlacements') !== -1
            || text.indexOf('playerAds') !== -1
            || text.indexOf('adSlots') !== -1
            || text.indexOf('promoted') !== -1
            || text.indexOf('tvMastheadRenderer') !== -1
            || text.indexOf('ad-free videos with Premium') !== -1
            || text.indexOf('YouTube Premium') !== -1
            || text.indexOf('no longer fully supports YouTube') !== -1;
        if (!hasSignal) {
            return text;
        }
        try {
            const parsed = JSON.parse(text);
            const hrefLower = (window.location.href || '').toLowerCase();
            const isLibraryOrHistory = hrefLower.indexOf('history') !== -1 || hrefLower.indexOf('library') !== -1;
            const filterFeed = !isLibraryOrHistory;
            const seenIds = (filterFeed && text.indexOf('shelfRenderer') !== -1) ? new Set() : null;
            cleanObject(parsed, 0, seenIds, filterFeed);
            return JSON.stringify(parsed);
        } catch (e) {
            return text;
        }
    }

    function shouldFilterApiUrl(url) {
        if (!url) return false;
        const s = String(url).toLowerCase();
        return s.indexOf('/youtubei/v1/player') !== -1 ||
               s.indexOf('/youtubei/v1/browse') !== -1 ||
               s.indexOf('/youtubei/v1/search') !== -1 ||
               s.indexOf('/youtubei/v1/next') !== -1 ||
               s.indexOf('/youtubei/v1/guide') !== -1;
    }

    function isAdApiUrl(url) {
        if (!url) return false;
        const s = String(url).toLowerCase();
        return s.indexOf('/youtubei/v1/player/ad_break') !== -1 ||
               s.indexOf('/pagead/') !== -1 ||
               s.indexOf('/api/stats/ads') !== -1 ||
               s.indexOf('/ptracking') !== -1 ||
               s.indexOf('/youtubei/v1/reel/') !== -1;
    }

    function boostPlayerRequestBody(url, body) {
        if (!url || !body || typeof body !== 'string') return body;
        if (String(url).toLowerCase().indexOf('/youtubei/v1/player') === -1) return body;
        try {
            const json = JSON.parse(body);
            if (json && json.context && json.context.client) {
                json.context.client.screenWidthPoints = 1920;
                json.context.client.screenHeightPoints = 1080;
                json.context.client.screenPixelDensity = 1;
                json.context.client.windowWidthPoints = 1920;
                json.context.client.windowHeightPoints = 1080;
                return JSON.stringify(json);
            }
        } catch (e) {}
        return body;
    }

    function isShortsBrowseBody(url, body) {
        if (!url || !body || typeof body !== 'string') return false;
        const u = String(url).toLowerCase();
        if (u.indexOf('/youtubei/v1/browse') === -1 && u.indexOf('/youtubei/v1/reel') === -1) return false;
        const b = body.toLowerCase();
        return b.indexOf('feshorts') !== -1;
    }

    // -------------------------------------------------------------------------
    // 2. Hook window.fetch
    // -------------------------------------------------------------------------
    const origFetch = window.fetch;
    if (origFetch) {
        window.fetch = async function (input, init) {
            const url = (typeof input === 'string') ? input : (input && input.url) || '';
            const reqBody = init && typeof init.body === 'string' ? init.body : '';
            if (isAdApiUrl(url) || isShortsBrowseBody(url, reqBody)) {
                return new Response('{}', {
                    status: 200,
                    headers: { 'Content-Type': 'application/json' }
                });
            }
            if (reqBody && String(url).toLowerCase().indexOf('/youtubei/v1/player') !== -1) {
                const patchedBody = boostPlayerRequestBody(url, reqBody);
                if (patchedBody !== reqBody) {
                    init = Object.assign({}, init, { body: patchedBody });
                }
            }
            const response = await origFetch.call(this, input, init);
            if (!shouldFilterApiUrl(url)) return response;
            try {
                const clone = response.clone();
                const text = await clone.text();
                const cleaned = sanitizeJsonText(text);
                if (cleaned !== text) {
                    const headers = new Headers(response.headers);
                    headers.delete('content-encoding');
                    headers.delete('content-length');
                    return new Response(cleaned, {
                        status: response.status,
                        statusText: response.statusText,
                        headers: headers
                    });
                }
            } catch (e) {}
            return response;
        };
    }

    // -------------------------------------------------------------------------
    // 3. Hook XMLHttpRequest
    // -------------------------------------------------------------------------
    const origOpen = XMLHttpRequest.prototype.open;
    const origSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, url) {
        this.__ctUrl = url ? String(url) : '';
        return origOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function () {
        const xhr = this;
        const url = xhr.__ctUrl || '';
        const bodyArg = arguments[0];
        if (isAdApiUrl(url) || isShortsBrowseBody(url, bodyArg)) {
            try {
                Object.defineProperty(xhr, 'readyState', { get: () => 4 });
                Object.defineProperty(xhr, 'status', { get: () => 200 });
                Object.defineProperty(xhr, 'responseText', { get: () => '{}' });
                Object.defineProperty(xhr, 'response', { get: () => '{}' });
            } catch (e) {}
            setTimeout(() => {
                xhr.dispatchEvent(new Event('readystatechange'));
                xhr.dispatchEvent(new Event('load'));
                xhr.dispatchEvent(new Event('loadend'));
            }, 0);
            return;
        }
        if (shouldFilterApiUrl(url)) {
            xhr.addEventListener('readystatechange', function () {
                if (xhr.readyState === 4 && xhr.status === 200) {
                    try {
                        if (!xhr.responseType || xhr.responseType === 'text') {
                            const orig = xhr.responseText;
                            const cleaned = sanitizeJsonText(orig);
                            if (cleaned !== orig) {
                                Object.defineProperty(xhr, 'responseText', { get: () => cleaned });
                                Object.defineProperty(xhr, 'response', { get: () => cleaned });
                            }
                        } else if (xhr.responseType === 'json' && xhr.response) {
                            const hrefLower = (window.location.href || '').toLowerCase();
                            const filterFeed = hrefLower.indexOf('history') === -1 && hrefLower.indexOf('library') === -1;
                            cleanObject(xhr.response, 0, null, filterFeed);
                        }
                    } catch (e) {}
                }
            }, true);
        }
        return origSend.call(this, boostPlayerRequestBody(url, bodyArg));
    };

    // -------------------------------------------------------------------------
    // 4. Hard-block Shorts navigation
    // -------------------------------------------------------------------------
    function redirectIfShorts() {
        const href = (window.location.href || '').toLowerCase();
        if (href.indexOf('/shorts') !== -1 || href.indexOf('feshorts') !== -1) {
            try {
                if (window.CleanTubeBridge) {
                    window.CleanTubeBridge.onShortsBlocked();
                }
            } catch (e) {}
            const v = document.querySelector('video');
            if (v) { try { v.pause(); } catch (e) {} }
            try {
                if (window.history.length > 1) {
                    window.history.back();
                } else {
                    window.location.replace('https://www.youtube.com/tv#/');
                }
            } catch (e) {
                window.location.replace('https://www.youtube.com/tv#/');
            }
            return true;
        }
        return false;
    }

    const origPush = history.pushState;
    const origReplace = history.replaceState;
    history.pushState = function (s, t, url) {
        if (url && String(url).toLowerCase().indexOf('/shorts') !== -1) {
            try { window.CleanTubeBridge && window.CleanTubeBridge.onShortsBlocked(); } catch (e) {}
            return;
        }
        const r = origPush.apply(this, arguments);
        checkUrlVideoId();
        return r;
    };
    history.replaceState = function (s, t, url) {
        if (url && String(url).toLowerCase().indexOf('/shorts') !== -1) {
            try { window.CleanTubeBridge && window.CleanTubeBridge.onShortsBlocked(); } catch (e) {}
            return;
        }
        const r = origReplace.apply(this, arguments);
        checkUrlVideoId();
        return r;
    };
    window.addEventListener('popstate', () => {
        redirectIfShorts();
        checkUrlVideoId();
    });
    window.addEventListener('hashchange', () => {
        redirectIfShorts();
        checkUrlVideoId();
    });

    // -------------------------------------------------------------------------
    // 5. Lightweight CSS (NO expensive :has() selectors that stall video frames)
    // -------------------------------------------------------------------------
    function injectCss() {
        try {
            const vp = document.querySelector('meta[name="viewport"]');
            if (vp && window.innerWidth && window.innerWidth < 1200) {
                vp.setAttribute('content', 'width=1920, initial-scale=0.5, user-scalable=no');
            }
        } catch (e) {}
        if (document.getElementById('cleantube-style')) return;
        const style = document.createElement('style');
        style.id = 'cleantube-style';
        style.textContent = `
            /* Modern dark video canvas instead of gray blank box while buffering,
               with a subtle GPU color-matrix punch tweak for SDR WebView playback. */
            video {
                background: #090b10 !important;
                filter: contrast(1.08) saturate(1.15) brightness(1.01);
            }
            html, body {
                background: #090b10 !important;
            }
            /* Hide unsupported-device alert banner so more video rows fit above the fold */
            ytlr-alert-with-button-renderer,
            ytlr-notification-action-renderer,
            .ytlr-alert-with-button-renderer {
                display: none !important;
            }
            /* Scope compact 16:9 sizing STRICTLY to 30rem video cards so channel avatars,
               square music albums, and tall movie posters keep their true aspect ratio! */
            div[style*="width: 30rem"][style*="inline-block"] {
                width: 22rem !important;
                margin-right: 1.25rem !important;
            }
            div[style*="width: 30rem"] ytlr-tile-renderer,
            ytlr-tile-renderer[style*="width: 30rem"] {
                width: 22rem !important;
                height: 18.2rem !important;
                min-height: 0 !important;
                border-radius: 10px !important;
                overflow: visible !important;
                margin-top: 0.9rem !important;
                margin-bottom: 0.25rem !important;
                padding-bottom: 0 !important;
                transition: transform 0.12s ease !important;
            }
            div[style*="width: 30rem"] ytlr-tile-renderer ytlr-tile-header-renderer,
            div[style*="width: 30rem"] ytlr-tile-renderer ytlr-thumbnail-details,
            div[style*="width: 30rem"] ytlr-tile-renderer .ytlr-thumbnail-details,
            div[style*="width: 30rem"] ytlr-tile-renderer yt-img-shadow,
            ytlr-tile-renderer[style*="width: 30rem"] ytlr-tile-header-renderer,
            ytlr-tile-renderer[style*="width: 30rem"] ytlr-thumbnail-details,
            ytlr-tile-renderer[style*="width: 30rem"] yt-img-shadow {
                width: 22rem !important;
                height: 12.375rem !important;
                max-height: 12.375rem !important;
                min-height: 0 !important;
                border-radius: 10px !important;
                overflow: hidden !important;
            }
            div[style*="width: 30rem"] ytlr-tile-renderer img,
            ytlr-tile-renderer[style*="width: 30rem"] img {
                width: 100% !important;
                height: 100% !important;
                object-fit: cover !important;
            }
            div[style*="width: 30rem"] ytlr-tile-renderer ytlr-tile-metadata-renderer,
            ytlr-tile-renderer[style*="width: 30rem"] ytlr-tile-metadata-renderer {
                margin-top: 0.4rem !important;
                padding: 0 !important;
                height: auto !important;
                overflow: visible !important;
            }
            div[style*="width: 30rem"] ytlr-tile-renderer yt-formatted-string,
            ytlr-tile-renderer[style*="width: 30rem"] yt-formatted-string {
                font-size: 1.15rem !important;
                line-height: 1.42rem !important;
                max-height: 1.55rem !important;
                white-space: nowrap !important;
                overflow: hidden !important;
                text-overflow: ellipsis !important;
            }
            /* Unmistakable high-contrast focus highlight on ANY selected tile (video, channel, album) */
            ytlr-tile-renderer.zylon-focus,
            ytlr-tile-renderer:focus {
                transform: scale(1.03) !important;
                z-index: 20 !important;
                outline: none !important;
            }
            /* Use inset + outer gold ring so ALL 4 sides stay razor-sharp even near shelf edges */
            ytlr-tile-renderer.zylon-focus ytlr-tile-header-renderer,
            ytlr-tile-renderer.zylon-focus ytlr-thumbnail-details,
            ytlr-tile-renderer:focus ytlr-tile-header-renderer,
            ytlr-tile-renderer:focus ytlr-thumbnail-details {
                box-shadow: inset 0 0 0 2.5px #F5C518, 0 0 0 3px #F5C518, 0 0 18px 2px rgba(245, 197, 24, 0.5) !important;
                border-radius: 10px !important;
            }
            ytlr-tile-renderer.zylon-focus ytlr-tile-header-renderer::after,
            ytlr-tile-renderer:focus ytlr-tile-header-renderer::after {
                content: '' !important;
                position: absolute !important;
                inset: 0 !important;
                border: 3px solid #F5C518 !important;
                border-radius: 10px !important;
                pointer-events: none !important;
                z-index: 30 !important;
            }
            ytlr-tile-renderer.zylon-focus ytlr-tile-metadata-renderer yt-formatted-string:first-of-type,
            ytlr-tile-renderer:focus ytlr-tile-metadata-renderer yt-formatted-string:first-of-type {
                color: #F5C518 !important;
            }
            /* Tight gold focus glow on standalone buttons/search only */
            ytlr-button-renderer.zylon-focus,
            ytlr-search-box.zylon-focus {
                outline: 2.5px solid #F5C518 !important;
                outline-offset: 2px !important;
                border-radius: 10px !important;
                box-shadow: 0 0 14px rgba(245, 197, 24, 0.45) !important;
            }
            /* Prevent mismatched outer outline around sidebar's rounded pill button */
            ytlr-guide-renderer .zylon-focus,
            ytlr-guide-section-renderer .zylon-focus,
            ytlr-guide-entry-renderer.zylon-focus,
            ytlr-guide-entry-renderer .zylon-focus,
            [role="tab"].zylon-focus {
                outline: none !important;
                box-shadow: none !important;
            }
            /* Fix the JS inline shelf wrapper height (was hardcoded 28.625rem -> 79px dead band!) */
            div[style*="28.625rem"],
            div[style*="height: 28.625rem"] {
                height: auto !important;
                margin-bottom: 1.1rem !important;
            }
            ytlr-shelf-renderer {
                height: auto !important;
                max-height: none !important;
                min-height: 0 !important;
                margin: 0 !important;
                padding: 0 !important;
                overflow: visible !important;
            }
            ytlr-shelf-header,
            ytlr-shelf-header > * {
                height: 2.1rem !important;
                margin-top: 0 !important;
                margin-bottom: 0.6rem !important;
                padding-top: 0 !important;
                padding-bottom: 0 !important;
            }
            ytlr-horizontal-list-renderer {
                height: auto !important;
                max-height: none !important;
                min-height: 0 !important;
                margin: 0 !important;
                padding: 0.55rem 0 0.45rem 0 !important;
                overflow: visible !important;
            }
            ytlr-horizontal-list-renderer > div,
            div[style*="width: 30rem"][style*="inline-block"] {
                overflow: visible !important;
                padding-top: 0.25rem !important;
            }
            ytd-reel-shelf-renderer,
            ytd-rich-shelf-renderer[is-shorts],
            ytd-reel-video-renderer,
            ytm-reel-shelf-renderer,
            ytm-shorts-lockup-view-model,
            ytm-shorts-lockup-view-model-v2,
            .ytp-ad-overlay-container,
            .ytp-ad-message-container,
            .ytp-ad-module,
            .video-ads,
            ytlr-ad-overlay-renderer,
            ytlr-promoted-video-renderer,
            ytlr-reel-shelf-renderer,
            ytlr-shorts-shelf-renderer,
            ytlr-shorts-lockup-renderer,
            ytlr-reel-item-renderer,
            ytlr-shorts-player-overlay-renderer,
            [overlay-style="SHORTS"],
            [thumbnail-style="SHORTS"],
            ytlr-tile-renderer[style*="SHORTS" i],
            ytlr-tile-renderer[data-style*="SHORTS" i],
            a[href*="/shorts"],
            ytd-display-ad-renderer,
            ytd-promoted-sparkles-web-renderer,
            ytd-in-feed-ad-layout-renderer,
            ytd-banner-promo-renderer,
            ytd-tv-masthead-renderer,
            ytd-statement-banner-renderer,
            .sparkles-light-cta {
                display: none !important;
                visibility: hidden !important;
            }
        `;
        (document.head || document.documentElement).appendChild(style);
    }

    // -------------------------------------------------------------------------
    // 6. SponsorBlock bridge
    // -------------------------------------------------------------------------
    function setVideoId(id) {
        if (!id || id.length !== 11 || id === state.videoId) return;
        state.videoId = id;
        state.segments = [];
        state.lastSkipKey = null;
        state.qualityAppliedFor = null;
        state.qualityRetries = 0;
        try {
            if (window.CleanTubeBridge && window.CleanTubeBridge.requestSponsorSegments) {
                window.CleanTubeBridge.requestSponsorSegments(id);
            }
        } catch (e) {}
    }

    function ensure1080p(player) {
        if (!player || !state.videoId) return;
        if (state.qualityAppliedFor === state.videoId && state.qualityRetries >= 2) return;
        try {
            const levels = (typeof player.getAvailableQualityLevels === 'function')
                ? player.getAvailableQualityLevels() : null;
            if (!Array.isArray(levels) || levels.length === 0) return;
            const has1080 = levels.indexOf('hd1080') !== -1;
            const target = has1080 ? 'hd1080' : (levels.indexOf('hd720') !== -1 ? 'hd720' : null);
            if (!target) return;
            const cur = (typeof player.getPlaybackQuality === 'function')
                ? player.getPlaybackQuality() : '';
            if (cur !== target) {
                if (typeof player.setPlaybackQualityRange === 'function') {
                    player.setPlaybackQualityRange(target, target);
                }
                if (typeof player.setPlaybackQuality === 'function') {
                    player.setPlaybackQuality(target);
                }
            }
            if (has1080) {
                state.qualityAppliedFor = state.videoId;
                state.qualityRetries = 4;
            } else {
                state.qualityRetries = (state.qualityRetries || 0) + 1;
                if (state.qualityRetries >= 4) {
                    state.qualityAppliedFor = state.videoId;
                }
            }
        } catch (e) {}
    }

    function checkUrlVideoId() {
        try {
            const href = window.location.href || '';
            const m = href.match(/[?&]v=([A-Za-z0-9_-]{11})/);
            if (m && m[1]) {
                setVideoId(m[1]);
            }
        } catch (e) {}
    }

    window.__cleanTubeSetSegments = function (videoId, segments) {
        if (videoId === state.videoId && Array.isArray(segments)) {
            state.segments = segments;
        }
    };

    // -------------------------------------------------------------------------
    // 7. Ultra-light playback monitor: ad auto-skip + SponsorBlock skip
    //    Avoids heavy querySelectorAll scans while video is actively playing.
    // -------------------------------------------------------------------------
    let cachedVideo = null;
    let cachedPlayer = null;
    let lastGuideScanAt = 0;
    let dismissedUnsupported = false;

    function isWatchRoute() {
        const href = (window.location.href || '').toLowerCase();
        return href.indexOf('/watch') !== -1 || href.indexOf('?v=') !== -1;
    }

    function updateCompactMode(isPlaying) {
        try {
            const root = document.documentElement;
            if (!root) return;
            const wantCompact = !isPlaying && !isWatchRoute();
            if (wantCompact) {
                if (!root.classList.contains('ct-compact')) root.classList.add('ct-compact');
            } else {
                if (root.classList.contains('ct-compact')) root.classList.remove('ct-compact');
            }
        } catch (e) {}
    }

    function dismissUnsupportedBanner() {
        if (dismissedUnsupported) return;
        try {
            const bodyText = document.body ? (document.body.innerText || '') : '';
            if (bodyText.indexOf('no longer fully supports YouTube') === -1) return;
            const candidates = document.querySelectorAll('div, ytlr-button-renderer, button, [role="button"]');
            for (let i = 0; i < candidates.length; i++) {
                const el = candidates[i];
                const txt = (el.textContent || '').trim().toLowerCase();
                if (txt === 'dismiss') {
                    // Verify it belongs to the unsupported-device notice, not another modal
                    let p = el.parentElement;
                    for (let d = 0; d < 6 && p; d++) {
                        const raw = (p.textContent || '');
                        if (raw.length < 260 && raw.toLowerCase().indexOf('no longer fully supports youtube') !== -1) {
                            dismissedUnsupported = true;
                            try { el.click(); } catch (e) {}
                            p.style.display = 'none';
                            return;
                        }
                        p = p.parentElement;
                    }
                }
            }
        } catch (e) {}
    }

    function tick() {
        if (redirectIfShorts()) return;
        checkUrlVideoId();

        if (!cachedVideo || !cachedVideo.isConnected) {
            cachedVideo = document.querySelector('video');
        }
        const video = cachedVideo;
        const isPlaying = video && !video.paused && !video.ended;
        const now = Date.now();
        updateCompactMode(isPlaying);
        if (!isPlaying && !isWatchRoute()) alignFocusedTile();

        // Only scan Shorts guide labels & unsupported banner when NOT actively playing video
        if (!isPlaying && now - lastGuideScanAt > 2000) {
            lastGuideScanAt = now;
            injectCss();
            startTrackObserver();
            dismissUnsupportedBanner();
            // Dynamically normalize any JS inline shelf-wrapper height/bottom gap on any section
            try {
                const shelves = document.querySelectorAll('ytlr-shelf-renderer');
                for (let i = 0; i < shelves.length; i++) {
                    const p = shelves[i].parentElement;
                    if (p && p.tagName === 'DIV' && p.style && p.style.height && p.style.height !== 'auto') {
                        p.style.height = 'auto';
                        p.style.marginBottom = '1.1rem';
                    }
                }
            } catch (e) {}
            try {
                if (window.ytInitialData && typeof window.ytInitialData === 'object') {
                    cleanObject(window.ytInitialData, 0, null, true);
                }
            } catch (e) {}
            try {
                const guideLabels = document.querySelectorAll('ytlr-guide-entry-renderer, [role="tab"], ytlr-chip-cloud-chip-renderer');
                for (let i = 0; i < guideLabels.length; i++) {
                    const el = guideLabels[i];
                    const txt = (el.textContent || '').trim().toLowerCase();
                    const aria = (el.getAttribute && (el.getAttribute('aria-label') || '')).trim().toLowerCase();
                    if (txt === 'shorts' || txt === 'youtube shorts' || aria === 'shorts' || aria === 'youtube shorts') {
                        el.style.display = 'none';
                    }
                }
            } catch (e) {}
            try {
                const shelves = document.querySelectorAll('ytlr-shelf-renderer');
                for (let i = 0; i < shelves.length; i++) {
                    const sh = shelves[i];
                    const hdr = sh.querySelector('ytlr-shelf-header, h1, h2, .ytlr-shelf-header__title, yt-formatted-string');
                    const hTxt = hdr ? (hdr.textContent || '').trim() : '';
                    if (hTxt && SHORTS_TITLE_RE.test(hTxt)) {
                        sh.style.display = 'none';
                        if (sh.parentElement && sh.parentElement.tagName === 'DIV') {
                            sh.parentElement.style.display = 'none';
                        }
                    }
                }
            } catch (e) {}
            try {
                const hrefLower = (window.location.href || '').toLowerCase();
                const isLibraryOrHistory = hrefLower.indexOf('history') !== -1 || hrefLower.indexOf('library') !== -1;
                const tiles = document.querySelectorAll('ytlr-tile-renderer');
                for (let i = 0; i < tiles.length; i++) {
                    const tile = tiles[i];
                    if (tile.style && tile.style.display === 'none') continue;
                    const wrap = tile.parentElement && tile.parentElement.style && tile.parentElement.style.display === 'inline-block' ? tile.parentElement : tile;
                    const txt = (tile.textContent || '');
                    if (SHORTS_HASHTAG_RE.test(txt)) {
                        wrap.style.display = 'none';
                        continue;
                    }
                    const hdr = tile.querySelector('ytlr-tile-header-renderer, ytlr-thumbnail-details') || tile;
                    const overlays = hdr.querySelectorAll('[overlay-style="SHORTS"], [style*="SHORTS" i], ytlr-thumbnail-overlay-time-status-renderer, ytlr-tile-metadata-badge-renderer, span, div');
                    let hideTile = false;
                    for (let j = 0; j < overlays.length; j++) {
                        const ov = overlays[j];
                        if (ov.children && ov.children.length > 0) continue;
                        const ot = (ov.textContent || '').trim();
                        if (!ot || ot.length > 10) continue;
                        const ol = ot.toLowerCase();
                        if (ol === 'shorts') {
                            hideTile = true;
                            break;
                        }
                        if (!isLibraryOrHistory && isShortDurationText(ot)) {
                            const tLower = txt.toLowerCase();
                            if (tLower.indexOf('live') === -1 && tLower.indexOf('upcoming') === -1) {
                                hideTile = true;
                                break;
                            }
                        }
                    }
                    if (hideTile) {
                        wrap.style.display = 'none';
                    }
                }
            } catch (e) {}
        }

        if (!video) return;

        if (!cachedPlayer || !cachedPlayer.isConnected) {
            cachedPlayer = document.querySelector('.html5-video-player, #movie_player');
        }
        const player = cachedPlayer;
        const isAdPlaying = player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));

        if (isAdPlaying) {
            // Only query skip buttons when an ad is actually playing
            const skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
            if (skipBtn && skipBtn.offsetParent !== null) {
                try { skipBtn.click(); } catch (e) {}
            }
            try {
                if (!video.muted) {
                    video.muted = true;
                    state.mutedByAd = true;
                }
                if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.1) {
                    video.currentTime = video.duration;
                }
                if (now - state.lastAdSkipAt > 2000) {
                    state.lastAdSkipAt = now;
                    window.CleanTubeBridge && window.CleanTubeBridge.onAdSkipped();
                }
            } catch (e) {}
            return;
        } else if (state.mutedByAd) {
            try { video.muted = false; } catch (e) {}
            state.mutedByAd = false;
        }

        if (!isPlaying || !isFinite(video.currentTime)) return;

        // Default every new video cleanly to 1080p (falls back to 720p if unavailable)
        ensure1080p(player);

        if (state.segments.length === 0) return;

        // SponsorBlock segment skipping (pure numeric loop, zero DOM cost)
        const t = video.currentTime;
        for (let i = 0; i < state.segments.length; i++) {
            const seg = state.segments[i];
            if (t >= seg.start && t < seg.end - 0.4) {
                const key = state.videoId + ':' + seg.start + ':' + seg.end;
                if (state.lastSkipKey === key && now - state.lastSkipAt < 4000) {
                    continue;
                }
                state.lastSkipKey = key;
                state.lastSkipAt = now;
                const skipped = Math.max(0, Math.round(seg.end - t));
                try {
                    video.currentTime = seg.end;
                    const label = CATEGORY_LABELS[seg.category] || 'Sponsor';
                    window.CleanTubeBridge && window.CleanTubeBridge.onSegmentSkipped(label, skipped);
                } catch (e) {}
                break;
            }
        }
    }

    // Intercept initial JSON globals if already defined later
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', () => {
            injectCss();
            redirectIfShorts();
        });
    } else {
        injectCss();
        redirectIfShorts();
    }

    // -------------------------------------------------------------------------
    // 8. Self-correcting scroll aligner for compact tiles
    //    YouTube TV shifts tracks via inline margin-left / margin-top assuming
    //    original 30rem x 28.625rem cards. After shrinking cards to 22rem x ~21rem,
    //    we adjust both tracks geometrically so no focused tile is ever clipped on
    //    left, right, top, or bottom in any section or scroll direction.
    // -------------------------------------------------------------------------
    let alignTimer = null;
    let isAligning = false;

    function findShiftTrack(startEl, axis) {
        let p = startEl ? startEl.parentElement : null;
        for (let d = 0; d < 14 && p && p !== document.body; d++) {
            try {
                const cs = getComputedStyle(p);
                // 1) Check inline margin-left / margin-top (Tizen / older TVHTML5)
                const rawM = axis === 'x' ? p.style.marginLeft : p.style.marginTop;
                if (rawM && rawM.trim() !== '') {
                    const px = parseFloat(axis === 'x' ? cs.marginLeft : cs.marginTop);
                    if (isFinite(px) && px < -2) {
                        return { el: p, kind: 'margin', value: px };
                    }
                }
                // 2) Check CSS transform translateX / translateY (PS4 / newer TVHTML5)
                const tr = cs.transform;
                if (tr && tr !== 'none' && typeof DOMMatrix === 'function') {
                    const m = new DOMMatrix(tr);
                    const tv = axis === 'x' ? m.m41 : m.m42;
                    if (isFinite(tv) && tv < -2) {
                        return { el: p, kind: 'transform', x: m.m41, y: m.m42 };
                    }
                }
            } catch (e) {}
            p = p.parentElement;
        }
        return null;
    }

    function applyTrackDelta(track, axis, deltaPx) {
        if (!track || !isFinite(deltaPx) || Math.abs(deltaPx) < 2) return;
        const el = track.el;
        if (track.kind === 'margin') {
            const next = Math.min(0, Math.round(track.value + deltaPx));
            if (Math.abs(next - track.value) > 1) {
                if (axis === 'x') el.style.marginLeft = next + 'px';
                else el.style.marginTop = next + 'px';
            }
        } else if (track.kind === 'transform') {
            const nx = axis === 'x' ? Math.min(0, Math.round(track.x + deltaPx)) : Math.round(track.x);
            const ny = axis === 'y' ? Math.min(0, Math.round(track.y + deltaPx)) : Math.round(track.y);
            el.style.transform = 'translate3d(' + nx + 'px, ' + ny + 'px, 0px)';
        }
    }

    function alignFocusedTile() {
        if (isAligning || isWatchRoute()) return;
        const ae = document.activeElement;
        const card = (ae && ae.tagName === 'YTLR-TILE-RENDERER')
            ? ae
            : document.querySelector('ytlr-tile-renderer.zylon-focus');
        if (!card) return;

        // Safe viewport bounds inside Search bar & left sidebar (proportional to 80rem width),
        // leaving room for the 1.03x scale-up and glowing gold focus ring.
        const vw = window.innerWidth || 980;
        const vh = window.innerHeight || 551;
        const rem = vw / 80;
        const safeLeft = Math.round(6.8 * rem);    // clear of sidebar + focus glow (~83px @ 980)
        const safeRight = Math.round(vw - 1.5 * rem);
        const safeTop = Math.round(10.2 * rem);    // clear of Search + shelf header + top glow (~125px @ 980)
        const safeBottom = Math.round(vh - 1.2 * rem);

        isAligning = true;
        try {
            const r = card.getBoundingClientRect();

            // Horizontal correction (supports both margin-left and transform: translateX)
            const hTrack = findShiftTrack(card, 'x');
            if (hTrack) {
                if (r.left < safeLeft - 2) {
                    applyTrackDelta(hTrack, 'x', safeLeft - r.left);
                } else if (r.right > safeRight + 2) {
                    applyTrackDelta(hTrack, 'x', -(r.right - safeRight));
                }
            }

            // Vertical correction (supports both margin-top and transform: translateY)
            const r2 = card.getBoundingClientRect();
            const vTrack = findShiftTrack(card, 'y');
            if (vTrack) {
                if (r2.top < safeTop - 2) {
                    applyTrackDelta(vTrack, 'y', safeTop - r2.top);
                } else if (r2.bottom > safeBottom + 2 && r2.height < (safeBottom - safeTop)) {
                    applyTrackDelta(vTrack, 'y', -(r2.bottom - safeBottom));
                }
            }
        } catch (e) {}
        isAligning = false;
    }

    function scheduleAlign() {
        if (isWatchRoute()) return;
        if (alignTimer) clearTimeout(alignTimer);
        requestAnimationFrame(alignFocusedTile);
        alignTimer = setTimeout(alignFocusedTile, 100);
    }

    document.addEventListener('keydown', function (ev) {
        const k = ev.keyCode;
        // D-pad Left/Up/Right/Down or Back/Home
        if (k === 37 || k === 38 || k === 39 || k === 40 || k === 27) {
            setTimeout(scheduleAlign, 16);
            setTimeout(alignFocusedTile, 220);
            setTimeout(alignFocusedTile, 380);
        }
    }, true);

    document.addEventListener('focusin', function () {
        if (!isWatchRoute()) scheduleAlign();
    }, true);

    // Watch YouTube's inline margin-left/margin-top/transform track updates directly
    function startTrackObserver() {
        if (!document.body || window.__ctTrackObs) return;
        window.__ctTrackObs = new MutationObserver(function (mutations) {
            if (isAligning || isWatchRoute()) return;
            for (let i = 0; i < mutations.length; i++) {
                const t = mutations[i].target;
                if (t && t.tagName === 'DIV' && t.style) {
                    const ml = t.style.marginLeft;
                    const mt = t.style.marginTop;
                    const tr = t.style.transform;
                    if ((ml && ml.indexOf('-') === 0) || (mt && mt.indexOf('-') === 0) || (tr && tr.indexOf('-') !== -1)) {
                        scheduleAlign();
                        break;
                    }
                }
            }
        });
        window.__ctTrackObs.observe(document.body, {
            attributes: true,
            attributeFilter: ['style'],
            subtree: true
        });
    }

    if (document.body) startTrackObserver();
    else document.addEventListener('DOMContentLoaded', startTrackObserver);

    // -------------------------------------------------------------------------
    // 9. Inject "Wi-Fi speed" toggle directly under "Stats for nerds" in the
    //    player Settings menu, with full D-pad support.
    // -------------------------------------------------------------------------
    let ctWifiSelected = false;
    let ctLastStatsEl = null;

    function getWifiSpeedState() {
        try {
            if (window.CleanTubeBridge && typeof window.CleanTubeBridge.isWifiSpeedEnabled === 'function') {
                return !!window.CleanTubeBridge.isWifiSpeedEnabled();
            }
        } catch (e) {}
        return false;
    }

    function updateWifiRowVisual() {
        const row = document.getElementById('ct-wifi-speed-row');
        if (!row) return;
        const on = getWifiSpeedState();
        const box = row.querySelector('.ct-wifi-box');
        if (box) {
            box.style.background = on ? '#F5C518' : 'transparent';
            box.style.borderColor = on ? '#F5C518' : (ctWifiSelected ? '#111827' : 'rgba(255,255,255,0.75)');
            box.textContent = on ? '✓' : '';
            box.style.color = '#0B0E14';
        }
        if (ctWifiSelected) {
            row.style.background = '#FFFFFF';
            row.style.color = '#0B0E14';
            row.style.boxShadow = '0 0 0 2.5px #F5C518, 0 0 14px rgba(245,197,24,0.45)';
        } else {
            row.style.background = 'rgba(255,255,255,0.08)';
            row.style.color = '#FFFFFF';
            row.style.boxShadow = 'none';
        }
    }

    function toggleWifiSpeed() {
        try {
            if (window.CleanTubeBridge && typeof window.CleanTubeBridge.setWifiSpeedEnabled === 'function') {
                window.CleanTubeBridge.setWifiSpeedEnabled(!getWifiSpeedState());
                setTimeout(updateWifiRowVisual, 60);
            }
        } catch (e) {}
    }

    function findStatsForNerdsItem() {
        const items = document.querySelectorAll('ytlr-toggle-button-renderer, ytlr-menu-item-renderer, [role="menuitem"], [role="option"], ytlr-button-renderer');
        for (let i = 0; i < items.length; i++) {
            const el = items[i];
            if (el.id === 'ct-wifi-speed-row') continue;
            const txt = (el.textContent || '').trim().toLowerCase();
            if (txt === 'stats for nerds') {
                const r = el.getBoundingClientRect();
                if (r.width > 80 && r.height > 20 && r.height < 120) {
                    return el;
                }
            }
        }
        return null;
    }

    function ensureWifiMenuRow() {
        const statsEl = findStatsForNerdsItem();
        if (!statsEl) {
            ctWifiSelected = false;
            ctLastStatsEl = null;
            return;
        }
        ctLastStatsEl = statsEl;
        const parent = statsEl.parentElement;
        if (!parent) return;
        const existing = document.getElementById('ct-wifi-speed-row');
        if (existing) {
            if (existing.parentElement === parent) {
                updateWifiRowVisual();
                return;
            }
            existing.remove();
        }
        const row = document.createElement('div');
        row.id = 'ct-wifi-speed-row';
        row.setAttribute('role', 'button');
        row.setAttribute('tabindex', '0');
        row.style.cssText = 'display:flex;align-items:center;justify-content:space-between;'
            + 'margin:0.45rem 0 0.25rem 0;padding:0.8rem 1.05rem;border-radius:0.75rem;'
            + 'font-family:Roboto,Arial,sans-serif;font-size:1.25rem;font-weight:500;'
            + 'cursor:pointer;transition:background 0.1s ease,box-shadow 0.1s ease;box-sizing:border-box;';
        const left = document.createElement('span');
        left.style.cssText = 'display:flex;align-items:center;gap:0.75rem;';
        const icon = document.createElement('span');
        icon.textContent = '↓';
        icon.style.cssText = 'font-weight:700;font-size:1.3rem;opacity:0.95;';
        const label = document.createElement('span');
        label.textContent = 'Wi-Fi speed';
        left.appendChild(icon);
        left.appendChild(label);
        const box = document.createElement('span');
        box.className = 'ct-wifi-box';
        box.style.cssText = 'width:1.45rem;height:1.45rem;border:2px solid rgba(255,255,255,0.75);'
            + 'border-radius:0.3rem;display:inline-flex;align-items:center;justify-content:center;'
            + 'font-size:1.05rem;font-weight:800;line-height:1;box-sizing:border-box;';
        row.appendChild(left);
        row.appendChild(box);
        row.addEventListener('click', function (e) {
            e.preventDefault();
            e.stopPropagation();
            toggleWifiSpeed();
        });
        statsEl.insertAdjacentElement('afterend', row);
        updateWifiRowVisual();
    }

    // D-pad integration inside player Settings menu for "Wi-Fi speed" row
    document.addEventListener('keydown', function (ev) {
        const row = document.getElementById('ct-wifi-speed-row');
        if (!row) {
            ctWifiSelected = false;
            return;
        }
        const k = ev.keyCode;
        // Down while "Stats for nerds" is focused -> move selection onto "Wi-Fi speed"
        if (!ctWifiSelected && k === 40 && ctLastStatsEl) {
            const ae = document.activeElement;
            if (ae && (ae === ctLastStatsEl || ctLastStatsEl.contains(ae) || ae.contains(ctLastStatsEl)
                || (ae.textContent || '').trim().toLowerCase() === 'stats for nerds')) {
                ev.preventDefault();
                ev.stopPropagation();
                ctWifiSelected = true;
                updateWifiRowVisual();
                try { row.scrollIntoView({ block: 'nearest' }); } catch (e) {}
                return;
            }
        }
        if (ctWifiSelected) {
            if (k === 13 || k === 32) { // OK / Enter / Space
                ev.preventDefault();
                ev.stopPropagation();
                toggleWifiSpeed();
                return;
            }
            if (k === 38) { // Up -> back to "Stats for nerds"
                ev.preventDefault();
                ev.stopPropagation();
                ctWifiSelected = false;
                updateWifiRowVisual();
                try { ctLastStatsEl && ctLastStatsEl.focus(); } catch (e) {}
                return;
            }
            if (k === 40) { // Stay cleanly on bottom row
                ev.preventDefault();
                ev.stopPropagation();
                return;
            }
            if (k === 27 || k === 37 || k === 39) { // Back/Left/Right releases selection
                ctWifiSelected = false;
                updateWifiRowVisual();
            }
        }
    }, true);

    setInterval(function () {
        try {
            if (isWatchRoute()) ensureWifiMenuRow();
        } catch (e) {}
        tick();
    }, 800);

    // -------------------------------------------------------------------------
    // 10. Startup auto-bypass for YouTube TV's "Who's watching?" account picker
    //     When multiple accounts/signed-out profiles exist in WebView storage,
    //     YouTube TV may still show the picker on cold launch even when the
    //     primary account is already signed in and pre-focused. This skips it
    //     once at startup while leaving manual "Switch account" untouched.
    // -------------------------------------------------------------------------
    const ctBootAt = Date.now();
    let ctPickerDone = false;
    let ctPickerAttempts = 0;
    let ctLastPickerClickAt = 0;
    let ctPickerCoverTimer = null;
    let ctPickerInterval = null;

    function showPickerCover() {
        try {
            if (document.getElementById('ct-picker-cover')) return;
            const cover = document.createElement('div');
            cover.id = 'ct-picker-cover';
            cover.style.cssText = 'position:fixed;inset:0;z-index:2147483647;'
                + 'background:#090b10;pointer-events:none;';
            (document.body || document.documentElement).appendChild(cover);
            if (ctPickerCoverTimer) clearTimeout(ctPickerCoverTimer);
            ctPickerCoverTimer = setTimeout(hidePickerCover, 2500);
        } catch (e) {}
    }

    function hidePickerCover() {
        try {
            if (ctPickerCoverTimer) {
                clearTimeout(ctPickerCoverTimer);
                ctPickerCoverTimer = null;
            }
            const cover = document.getElementById('ct-picker-cover');
            if (cover) cover.remove();
        } catch (e) {}
    }

    function stopPickerWatcher() {
        ctPickerDone = true;
        hidePickerCover();
        if (ctPickerInterval) {
            clearInterval(ctPickerInterval);
            ctPickerInterval = null;
        }
    }

    function hasVisibleWatchAsGuest() {
        try {
            const nodes = document.querySelectorAll('button, ytlr-button-renderer, [role="button"], yt-formatted-string, span, div');
            for (let i = 0; i < nodes.length; i++) {
                const el = nodes[i];
                if (el.children && el.children.length > 3) continue;
                const txt = (el.textContent || '').trim().toLowerCase();
                if (txt === 'watch as guest') {
                    const r = el.getBoundingClientRect();
                    if (r.width > 40 && r.height > 16) return true;
                }
            }
        } catch (e) {}
        return false;
    }

    function isAccountPickerScreen() {
        try {
            const bodyText = document.body ? (document.body.innerText || '').toLowerCase() : '';
            if (!bodyText) return false;
            if (bodyText.indexOf('remove account') !== -1) return false;
            if (bodyText.indexOf('watch as guest') !== -1 && hasVisibleWatchAsGuest()) {
                return true;
            }
            if ((bodyText.indexOf("who's watching") !== -1 || bodyText.indexOf("who\u2019s watching") !== -1)
                && bodyText.indexOf('add account') !== -1) {
                return true;
            }
        } catch (e) {}
        return false;
    }

    function isSafeSignedInFocus(el) {
        if (!el) return false;
        const raw = (el.textContent || '').trim().toLowerCase();
        const aria = (el.getAttribute && (el.getAttribute('aria-label') || '')).trim().toLowerCase();
        const combined = (raw + ' ' + aria).trim();
        if (combined === '+') return false;
        const blocked = [
            'watch as guest',
            'add account',
            'remove account',
            'settings',
            'signed out',
            'sign in',
            'use youtube signed out',
            'manage accounts'
        ];
        for (let i = 0; i < blocked.length; i++) {
            if (combined.indexOf(blocked[i]) !== -1) return false;
        }
        // If text is empty (e.g. avatar rendered in a sibling node), require a large visible tile
        if (!combined) {
            try {
                const r = el.getBoundingClientRect();
                return r.width >= 60 && r.height >= 60;
            } catch (e) {
                return false;
            }
        }
        return true;
    }

    function checkStartupAccountPicker() {
        patchEnvFlags(window.environment);
        patchYtCfg();

        if (ctPickerDone) return;
        const now = Date.now();
        const elapsed = now - ctBootAt;
        if (elapsed > 25000 || isWatchRoute()) {
            stopPickerWatcher();
            return;
        }

        const video = document.querySelector('video');
        if (video && !video.paused && !video.ended) {
            stopPickerWatcher();
            return;
        }

        const pickerVisible = isAccountPickerScreen();
        if (!pickerVisible) {
            // Once Home feed / guide is up (and picker is gone), finish permanently
            if (ctPickerAttempts > 0 || document.querySelector('ytlr-shelf-renderer, ytlr-guide-renderer')) {
                stopPickerWatcher();
            }
            return;
        }

        // Wait for YouTube TV to finish transitioning after a previous confirm click
        // so we never accidentally press OK on a Home video tile.
        if (ctPickerAttempts > 0 && now - ctLastPickerClickAt < 2500) {
            return;
        }

        // Pick the focused element (preferring .zylon-focus if activeElement is body/generic wrapper)
        const focused = document.querySelector('.zylon-focus')
            || (document.activeElement && document.activeElement !== document.body ? document.activeElement : null);
        if (!isSafeSignedInFocus(focused)) {
            if (ctPickerAttempts >= 2) stopPickerWatcher();
            return;
        }

        if (ctPickerAttempts >= 2) {
            stopPickerWatcher();
            return;
        }

        ctPickerAttempts++;
        ctLastPickerClickAt = now;
        showPickerCover();
        try {
            if (window.CleanTubeBridge && typeof window.CleanTubeBridge.confirmAccountSelection === 'function') {
                window.CleanTubeBridge.confirmAccountSelection();
            } else if (typeof focused.click === 'function') {
                focused.click();
            } else {
                focused.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                focused.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', keyCode: 13, which: 13, bubbles: true }));
            }
        } catch (e) {}
    }

    ctPickerInterval = setInterval(checkStartupAccountPicker, 180);
    setTimeout(checkStartupAccountPicker, 50);
})();
