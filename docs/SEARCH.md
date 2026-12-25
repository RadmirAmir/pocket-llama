# Background search on the phone

Web search is an optional chat tool. The conversation shows the tool's actions and source links. Only a tap on a link opens a source.

## Providers

The embedded SearXNG scheduler requests public feeds and APIs.

- For news, try Google News RSS first. Add a one-week filter to undated Google queries or a one-day filter for requests about today. Preserve explicit date operators and years. If Google returns no usable evidence, Bing News RSS receives the original query with a Russian or English language header. This fallback can cover a different time period.
- For general questions, query Bing RSS and the Wikipedia API concurrently. Keep valid results from a provider even if another fails.

The app identifies itself as PocketLlama. It rejects browser pages and script responses even when the provider labels them as XML. No provider page is rendered inside the app. Rate limits and provider failures can still interrupt search. The chat displays failures inline.

At most six public results are returned per lookup. News is sorted by supplied
publication time. Google News descriptions commonly repeat headlines: those
results are marked headline-only, not presented as downloaded articles. Source
cards show publication dates and publisher metadata when supplied. General
results are snippets, not full pages. Linked pages are not fetched automatically.

## Agent and limits

The [native agent](AGENT.md) writes queries, reads results and decides whether to
refine or finish. The whole turn has three tool calls, five planning decisions,
a 1,024-token planning input and 96-token planning output ceiling. Final evidence
is capped at six deduplicated passages and fitted using the actual tokenizer.

The Python child and connection pools are reused within one turn, then closed
before final model generation or embedding. General-provider network requests
can overlap; model inference and tool calls remain sequential. Provider stages
have a seven-second engine timeout; the loopback read is bounded to 24 seconds.
Cancellation/consent/vault checks run throughout. Restored chat history cannot
grant native web consent.

## Privacy

Generated queries, up to 1,000 characters, and the public IP go to the selected
providers. A query can contain private details selected by the model from
conversation, attachments or personal knowledge. Full files, embeddings and
whole chat objects are not attached. Remote browser resources, provider cookies
and browser local storage are not created by search.

Search starts off in a new conversation and requires native confirmation.
Actions and result snippets use the existing encrypted chat history. Keep web
off for information you do not want sent to external sites.

## Runtime and verification

The SearXNG revision and CPython/native dependencies remain pinned in
search-runtime.lock.json. The actual SearXNG scheduler, network stack, parsers
and result container execute each lookup. RSS XML does not load DTDs or resolve
entities. The authenticated loopback server rejects browser Origin, arbitrary
parameters and oversized input. Engine caches are in memory; provider/query
logging is disabled.

The required search bundle has three files: server.py, python.zip and
runtime-id.txt. All distribution builders validate them. Upstream source and
license notices remain in the Python archive and notices/SearXNG*.

Deterministic tests cover real SearXNG parsing, RSS dates/headline limits, API
fallback, private-link filtering, verified TLS and certificate rejection,
consent and cancellation. Live host probes use public synthetic RU news, EN
news and general queries without mocking responses. The Android probe also
makes real public news/general requests through the production Bionic CPython
bridge and checks that search opens no other window. See the [4.0.0 test run](https://github.com/RadmirAmir/pocket-llama/actions/runs/51861966926) and
[historical 0.13.2 validation](VALIDATION-0.13.2.md). Availability varies with
the provider and network. An offline chat can still answer without this tool.
