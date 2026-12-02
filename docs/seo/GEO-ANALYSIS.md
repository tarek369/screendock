# GEO Analysis: screendock.cressu.com

Audited 2026-12-02, the day of the site redesign. Live pages were fetched and
diffed against `cloudflare-worker/public/` (/, /de/, /mac/, /compare/ are
byte-identical to local source). Previous audit: 2026-10-26 (67/100).
No rank tracker or DataForSEO was used, so platform scores are qualitative.
Reddit, YouTube and Wikipedia cannot be checked by these tools; brand mentions
below are "unverified" unless stated.

## 1. GEO Readiness Score: 73/100 (was 67)

| Dimension | Weight | Score | Why |
|---|---|---|---|
| Citability | 25% | 72 | "What is ScreenDock?" block, DRM/FAQ answers, spec list, honest compare table. Weaknesses: the new Touch for Mac claims have no answer block on the home page for "can I control a Mac from an Android tablet", compare page is stale and doesn't mention Touch, version facts conflict. |
| Structural readability | 20% | 85 | One H1 per page, clean H2s, tables, ordered steps, question-form FAQ. Home H2s are mostly slogans ("Connected in three taps.") rather than queries. |
| Multi-modal | 15% | 80 | 27 images, demo video with EN/DE captions, VideoObject schema. The YouTube promo video is not linked or embedded anywhere on the site. 3 empty alts are decorative icons (fine). |
| Authority and brand | 20% | 35 | Maker named only as the org "Cressu"; Organization `sameAs` lists only a GitHub user. No YouTube or Reddit URL in schema or on page. Dates are now visible on guides. No ratings shown. |
| Technical accessibility | 20% | 95 | Static HTML, 200 for every bot UA tested, sitemap with hreflang, canonicals, OG tags, 404 page. |

Weighted: 0.25*72 + 0.20*85 + 0.15*80 + 0.20*35 + 0.20*95 = 73.

## 2. AI crawler access

robots.txt (live == local): `User-agent: * / Allow: /` plus Sitemap line.
Each UA below got HTTP 200 with the full 33 KB home page (spoofed UA, one IP).

Search/citation crawlers (these govern visibility):

| Crawler | Governs | Status |
|---|---|---|
| Googlebot | Google Search, AI Overviews, AI Mode | Allowed |
| OAI-SearchBot | ChatGPT Search | Allowed |
| Claude-SearchBot | Claude search | Allowed |
| PerplexityBot | Perplexity | Allowed |
| bingbot | Bing, Copilot | Allowed |
| Applebot | Siri / Spotlight / Safari | Allowed |

Training / optional (licensing choice, not visibility):

| Crawler | Governs | Status |
|---|---|---|
| GPTBot | OpenAI training | Allowed |
| ClaudeBot | Anthropic training | Allowed |
| Google-Extended | Gemini/Vertex training and grounding | Allowed (no rule) |
| Applebot-Extended | Apple Intelligence training | Allowed (no rule) |
| CCBot | Common Crawl | Allowed |

Allowing training fits an open-source product that wants to be known.
Caveat: UA spoofing does not test Cloudflare AI Crawl Control, which can block
verified bots by IP. Owner should confirm in the Cloudflare dashboard that the
search bots above are not set to Block.

## 3. llms.txt and RSL

- `/llms.txt`: present, live == local, well-formed (H1, blockquote summary,
  link list, "Key facts"). It already includes /mac/ and the Touch feature.
  Google says it does not use llms.txt, so it carries no score weight.
- Problems in it: it says Touch needs "ScreenDock 0.3.12+" while the home page
  says latest version 0.3.11 (see section 5). The compare link text does not
  mention AirPlay Server (jqssun), which the page now compares.
- RSL 1.0: not present. Optional; no action needed for visibility.

## 4. Passage citability

Strong, self-contained (keep):
- Home "What is ScreenDock?" paragraph (about 85 words, direct definition first).
- FAQ: "Can Android receive AirPlay?", DRM answer, "Why doesn't it show up".
- Spec list and Free vs Pro blocks with exact limits (10 min, 30-minute break, $9.99 once).
- /mac/ intro paragraph and "What you need" table.
- /compare/ table plus "Pick X if" blocks (balanced, names a case for staying with AirScreen).

Gaps:
- Home page has a Touch section and one FAQ entry, but no 40-60 word direct
  answer to "Can I control a Mac from an Android tablet?" in an answer block.
- /compare/: title and H1 say three apps, body compares four; "Last checked 26
  October 2026" is over 5 weeks old; it does not mention touch control, the new
  differentiator.
- Home H2s are slogans. Guide pages and /mac/ have a few question-form H2s
  ("Questions" on /mac/ is generic).

## 5. Factual consistency problems (fix first, AI systems quote these)

1. **Version conflict.** `index.html` shows "Latest version 0.3.11, updated
   December 2026" and JSON-LD `softwareVersion: 0.3.11`, but the same page says
   touch control "needs ScreenDock 0.3.12 or later", and `app/build.gradle`
   has versionName 0.3.12 (vc20). Verify what is live on Google Play; if
   0.3.12 is live, update both strings (and /de/); if not, the Touch copy
   promises a version users cannot install yet.
2. **Stale compare page** (see section 4). Facts there were sourced from Play
   listings in October; re-verify before re-dating.
3. **FAQPage schema on /mac/.** The 2026-10-26 report recommended against
   FAQPage (Google retired FAQ rich results). It is harmless to AI parsing but
   inconsistent with the other pages; keep or remove deliberately.
4. **/mac/ SoftwareApplication has no `softwareVersion`.** The Touch helper
   release (0.1.1 per git log and appcast) is not stated on the page.
5. `www.screendock.cressu.com` does not resolve. Fine unless links exist with www.

## 6. Authority and brand signals

| Signal | Status |
|---|---|
| Maker | "Made by Cressu" with link to cressu.com; no named person. |
| Organization schema | Present; `sameAs` only `github.com/tarek369`. |
| Dates | Visible `<time>` on guide pages and compare; home has "updated December 2026" text but no `<time>` element. |
| Citations | Compare page cites listings only in prose, no outbound links to each competitor's listing/README. |
| Open source | GitHub repo public, GPLv3, linked from home, /mac/, compare. |
| YouTube | A promo video exists on Play (id 6sx78YB4GuQ per project notes) but no site page links or embeds it, and it is not in schema. |
| Reddit | Posts made around 2026-10-19 per previous notes; unverified (blocked to tools). |
| AlternativeTo | Listed (in `sameAs`); no reviews known. |
| Wikipedia / Wikidata | None, not expected. |
| Ratings | None shown; do not add `aggregateRating` until real. |

## 7. Platform readiness (qualitative, not measured)

| Platform | Score | Main limiter |
|---|---|---|
| Google AI Overviews / AI Mode | 60 | Depends on indexing and ranking; page quality is good. Confirm sitemap in Search Console. |
| ChatGPT Search | 45 | Bing index dependence; no verified Reddit/YouTube/Wikipedia footprint. |
| Perplexity | 40 | Favors Reddit and forums; no verified thread coverage. |
| Bing Copilot | 45 | Bing Webmaster Tools and IndexNow status unknown. |

## 8. Technical

Server-rendered static HTML on Cloudflare Workers assets; copy, tables, FAQ and
JSON-LD are in the first response. JS only drives hero demo and install bar.
Cache headers: /assets immutable 1 year (rename on replace), good. Canonicals
and hreflang (en/de/x-default) correct on / and /de/. Sitemap lastmod values
match page dateModified. Mac download and `appcast.xml` return 200.

## 9. Prioritized recommendations

### Site file changes
1. **Resolve the version conflict** (`public/index.html`, `public/de/index.html`,
   `public/llms.txt`, JSON-LD `softwareVersion`). Effort 10 min.
2. **Refresh `/compare/`** (hand-written): re-verify the four competitors on
   their listings, add a "Touch control for a Mac" row (ScreenDock: yes, Mac
   only, needs Pro and the free ScreenDock Touch helper; competitors: only fill
   what their listing/README states, otherwise "Not stated"), fix title/H1 to
   say four apps or drop AirPlay Server, bump `<time>`, `dateModified`, and the
   sitemap `lastmod`. Effort 45 min.
3. **Add a direct answer for Touch on the home FAQ and /mac/**. Suggested text:
   "Can I control my Mac from an Android tablet? Yes. Mirror the Mac to
   ScreenDock, install the free ScreenDock Touch app on the Mac, and pair once
   with a 6-digit code. Taps, drags, two-finger scrolling, right-click and
   typing on the tablet then control the Mac. It needs ScreenDock Pro on the
   tablet and works with Macs only, not iPhone or iPad." Change /mac/ H2
   "Questions" to "ScreenDock Touch questions". Effort 15 min.
4. **Link and embed the YouTube promo video** on the home demo section (link
   "Watch on YouTube") and add it to the VideoObject as `embedUrl`
   (`https://www.youtube.com/embed/6sx78YB4GuQ`); add the channel/video to
   Organization `sameAs` once the channel URL is known. Effort 15 min.
5. **Schema tidy:** add `softwareVersion` and `datePublished` to the /mac/
   SoftwareApplication using the current Touch release; add `"author"` or
   `"founder"` Person to Organization only if the owner approves naming
   himself; add `<time datetime="2026-12-02">` around the home "updated" text.
   Effort 20 min.
6. **llms.txt:** change the compare line to "ScreenDock vs AirScreen vs
   Mirroring360 vs AirPlay Server", and fix the version wording after item 1.
   Effort 5 min.
7. **Compare page citations:** link each competitor's name to its Play listing
   or README in the table so claims are traceable. Effort 10 min.
8. Optional: turn two home H2s into question form, for example "How do I mirror
   an iPhone, iPad or Mac to Android?" over the three-step block. Effort 5 min.

### Off-site actions for the owner
1. Submit `sitemap.xml` in Google Search Console and Bing Webmaster Tools;
   add IndexNow to the deploy. Confirm Cloudflare AI Crawl Control is not
   blocking OAI-SearchBot, Claude-SearchBot or PerplexityBot.
2. YouTube: upload a 60-90 second Touch-for-Mac demo and a setup walkthrough;
   title with the plain query ("Use an Android tablet as a touchscreen for your
   Mac"). YouTube mentions are the strongest brand correlate in the cited
   third-party data.
3. Reddit/forums: answer existing "AirPlay to Android" and "Mac touchscreen
   second display" threads with a disclosed-maker comment; Show HN framed on
   open source plus Touch.
4. AlternativeTo: add reviews and tag as alternative to AirScreen; add the Touch
   helper as a feature.
5. Ask for Play ratings; once real, add `aggregateRating` to schema.
6. Wikidata: create an item only if notability criteria are met; otherwise skip.
7. List ScreenDock Touch on the Homebrew tap page and GitHub README with the
   same plain-language definition used on the site.
