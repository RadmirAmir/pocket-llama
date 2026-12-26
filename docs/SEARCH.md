# Background search on the phone

Web search is an optional chat tool. The conversation shows the tool's actions and source links. Only a tap on a link opens a source.

## Providers

The embedded SearXNG scheduler contacts the providers for the installed
edition. Search runs in the background without opening a browser.

### Google Play 4.1.3 test APK

The [Play worker](../distribution/play/search/server.py) tries [Exa MCP](https://exa.ai/mcp)
first for **both general web questions and news**. It calls
`web_search_exa` at `https://mcp.exa.ai/mcp?tools=web_search_exa`. A general
query asks for relevant pages with an emphasis on primary sources and
official sites. A news query asks for recent reporting and includes the
current UTC date. Exa is the only MCP service the worker calls. It uses
HTTPS POST and treats replies as untrusted data.

If Exa fails, reaches a limit or returns no usable sources, SearXNG
automatically tries [ReaderFunded](https://readerfunded.com/api) in either
mode. Its index covers only sites supported by their readers. The worker
sends an HTTPS GET to `https://readerfunded.com/api/search` with the query
(`q`), preferred language (`lang`) and `top=10`. For news, it requests
`sort=recent` and a day or week of results (`t=day` or `t=week`). For this
request only, it removes generic news words on the phone if the remaining
words still identify a topic.

If ReaderFunded also fails or has no usable results, the next providers
depend on the mode. They receive the original query where needed.

- General search queries Wiby and Wikipedia in parallel.
- News search queries GDELT first. If GDELT also fails or has no usable
  stories, it queries Hacker News through Algolia and requests the daily
  Wikipedia news feed in parallel. The feed request specifies only the date
  and language. Pocket matches stories to the topic on the phone.

The first stage with usable sources ends the lookup. Exa's free access has
[network and rate limits](https://exa.ai/docs/get-started/exa-mcp). The APK
contains no provider API key. On IPv6 or proxied connections the fallback
providers may handle every lookup.

[ReaderFunded's search terms](https://readerfunded.com/api#credit) allow
free use for any purpose with attribution. Display a clickable link to
[ReaderFunded](https://readerfunded.com/) with its results. No registration,
API key or individually negotiated agreement is needed for this search.

### Community edition

- For news, try Google News RSS first. Add a one-week filter to undated Google queries or a one-day filter for requests about today. Preserve explicit date operators and years. If Google returns no usable evidence, Bing News RSS receives the original query with a Russian or English language header. This fallback can cover a different time period.
- For general questions, query Bing RSS and the Wikipedia API concurrently. Keep valid results from a provider even if another fails.
- The RSS parser rejects HTML pages and scripts even when the provider labels them as XML.

## Results

The app identifies itself as PocketLlama. No provider page is rendered inside the app. Rate limits and provider failures can still interrupt search. The chat displays failures inline.

At most six public results are returned per lookup. News is sorted by supplied
publication time. When only a headline is available, the result is marked
headline-only. This is common with Google News in the community edition. Source
cards show publication dates and publisher metadata when supplied. General
results show excerpts. Pocket does not fetch linked pages automatically.

## Agent and limits

The [native agent](AGENT.md) writes queries, reads results and decides whether to
refine or finish. The whole turn has three tool calls, five planning decisions,
a 1,024-token planning input and 96-token planning output ceiling. Final evidence
is capped at six deduplicated passages and fitted using the actual tokenizer.

The Python child and connection pools are reused within one turn, then closed
before final model generation or embedding. Requests within a provider stage
can overlap. Model inference and tool calls remain sequential. Play allows
up to eight seconds for ReaderFunded and five seconds for each other engine.
The whole lookup is capped at 21 seconds, including any wait
to space out Exa requests. The community engine timeout is seven seconds.
The loopback read is bounded to 24 seconds. Cancellation, consent and vault
checks run throughout. Restored chat history cannot grant native web consent.

## Privacy

The agent limits a query to 320 Unicode code points. The worker accepts up to
1,000 characters. Providers see the public IP address and, in Play, the app
version. A query can contain private details selected by the model from
conversation, attachments or personal knowledge. Full files, embeddings and
whole chat objects are not attached. Background search creates no browser
cookies or local storage. Opening links in an external browser uses that
browser's settings.

Search starts off in a new conversation and requires native confirmation.
While enabled, one answer can involve several searches without a separate
prompt for each. Actions and result snippets use the existing encrypted chat
history. Leave web search off for personal or confidential material.

For each Play lookup Exa receives a single model-generated text query and
a standard instruction for the selected mode. [Exa's terms §1.2](https://exa.ai/terms)
allow it to use queries and results to provide and improve services. Its
[privacy policy](https://exa.ai/privacy-policy) describes training on query
data and asks users to keep personal information out of searches.
ReaderFunded [logs](https://readerfunded.com/api#limits) the query,
result count, processing time and User-Agent. See the
[ReaderFunded privacy policy](https://readerfunded.com/privacy).
Clearing local history cannot erase a provider's records.

## Runtime and verification

The SearXNG revision and CPython/native dependencies remain pinned in
search-runtime.lock.json. The actual SearXNG scheduler, network stack, parsers
and result container execute each lookup. RSS XML does not load DTDs or resolve
entities. The authenticated loopback server rejects browser Origin, arbitrary
parameters and oversized input. Engine caches are in memory. The worker
disables logging of providers and queries.

The search runtime includes `server.py`, `python.zip` and `runtime-id.txt`.
All distribution builders validate them. Upstream source and license notices
remain in the Python archive and notices/SearXNG*. Play also bundles an
[exportable source archive](PLAY-SEARCH-SOURCES.md). Follow that guide to
test the Play worker with simulated responses or fixed public queries.
Use `python3 scripts/test-play-search.py --exa-rate-limit` to exercise
the live fallback after a simulated Exa rate limit.

Deterministic tests cover real SearXNG parsing, RSS dates/headline limits, API
fallback, private-link filtering, verified TLS and certificate rejection,
consent and cancellation. Live host probes use public synthetic RU news, EN
news and general queries without mocking responses. The Android probe also
makes real public news/general requests through the production Bionic CPython
bridge and checks that search opens no other window. See the [4.0.0 test run](https://github.com/RadmirAmir/pocket-llama/actions/runs/51861966926) and
[historical 0.13.2 validation](VALIDATION-0.13.2.md). Availability varies with
the provider and network. An offline chat can still answer without this tool.
