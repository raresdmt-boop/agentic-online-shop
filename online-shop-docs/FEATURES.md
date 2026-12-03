# online-shop — features

Fiecare feature are commit-urile lui, în ordinea în care s-a construit: `git show <hash>` arată exact ce s-a scris.

Fiecare feature are „Gata când”: comenzi cu rezultatul așteptat, care se pot rula. Presupun stiva locală pornită (`cd online-shop-ops && docker compose up -d --wait`) și, unde apare `$TOKEN`, tokenul unui cont cu rolul `ADMIN` (`bash create-admin.sh <email> <parola> "<nume>"`):

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=online-shop-cli -d scope=mcp \
  --data-urlencode "username=<email>" --data-urlencode "password=<parola>" \
  http://localhost/realms/online-shop/protocol/openid-connect/token | jq -r .access_token)
```

Testele (`mvn verify` în `online-shop-api` și `online-shop-ai`) acoperă scrierile și cazurile de eroare; comenzile de mai jos arată featureul pe stiva pornită.

## F1 — `Product` CRUD

Tiparul de endpoint de la A la Z, pe un singur domeniu.

| Pas | Commit |
|---|---|
| migrare Flyway, entitate, repository | `dba80c1` |
| servicii command / query + teste unit | `7d8ddc7` |
| controller + `GlobalExceptionHandler` (`ProblemDetail`) + teste `@WebMvcTest` | `3be7d84` |
| teste de integrare pe MySQL din Testcontainers | `382220a` |

Fișiere: `online-shop-api/src/main/java/ro/mycode/onlineshop/products/`, `system/`, `db/migration/V1__create_products.sql`.

**Gata când:**

- `curl -s -o /dev/null -w '%{http_code}' http://localhost/api/products/1` → `200`; `curl -s -o /dev/null -w '%{http_code}' -X POST http://localhost/api/products` → `401`;
- `ProductIT` verde în `mvn verify`: creare, citire, modificare, ștergere, 404, 409 la nume duplicat.

## F2 — `Category` + căutare paginată

Același tipar a doua oară, plus relație, filtre și paginare în repository.

| Pas | Commit |
|---|---|
| migrare, servicii, căutare paginată pe produse | `af120a9` |
| controller | `fa2861d` |
| teste de integrare | `c91fe80` |

**Gata când:**

- `curl -s 'http://localhost/api/products?search=key&size=2' | jq '{totalElements, n: (.content|length)}'` → `totalElements` ≥ 1 și `n` ≤ 2; `curl -s http://localhost/api/categories | jq length` → cel puțin 1;
- `CategoryIT` verde.

## F3 — login și permisiuni

| Pas | Commit |
|---|---|
| utilizatori, roluri, permisiuni, `GET /api/users/me` | `deff11d` |
| filtru JWT, securitate stateless, CORS, admin inițial | `6834631` |
| register și login | `6a006ae` |
| teste de integrare cu login real (401 / 403 / 201) | `74f6ad7` |

**Gata când:**

- `curl -s -H "Authorization: Bearer $TOKEN" http://localhost/api/users/me | jq .roles` → conține `"ADMIN"`; fără antet → `401`; cu tokenul unui `CUSTOMER`, `POST /api/products` → `403`;
- `SecurityIT` verde (401 / 403 / 201 cu token real din Keycloak).

## F4 — coș și comenzi

| Pas | Commit |
|---|---|
| coș | `beb30ce` |
| plasare comandă (tranzacție, stoc), stări, listare admin | `6cf0417` |
| catalog de pornire (V5) | `2f39179` |
| teste de integrare pe fluxul complet | `a1bb017` |

**Gata când:**

- `curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $TOKEN" http://localhost/api/cart` → `200`; `curl -s -X POST -H "Authorization: Bearer $TOKEN" http://localhost/api/orders` cu coșul gol → `409` cu `detail` „Cannot place an order with an empty cart”;
- `CartIT`, `OrderIT` și `CatalogSeedIT` verzi (plasare comandă, stoc, stări, 404 pe comanda altuia).

## F5 — server MCP (`online-shop-ai`)

| Pas | Commit |
|---|---|
| serviciul nou, securitate JWT comună cu API-ul | `ff624bb` |
| clientul HTTP spre API | `4d0d973` |
| uneltele MCP | `661d300` |

**Gata când:**

- `SHOP_EMAIL=<email> SHOP_PASSWORD=<parola> bash online-shop-ops/probe-mcp.sh` → cele cinci unelte pentru `ADMIN` (`search_products`, `get_product`, `list_categories`, `list_my_orders`, `get_order`);
- `McpServerIT` verde.

## F6 — asistent RAG (`online-shop-ai`)

| Pas | Commit |
|---|---|
| documentele magazinului (`online-shop-docs/knowledge/`) | `acb4bea` |
| indexare pgvector, căutare, răspuns prin Claude | `6a6fed6` |
| imaginea Docker | `7494334` |
| prefixele E5, documente de produs în română, răspuns în text simplu | `cb64cbc` |

**Gata când:**

- `curl -s -X POST -H "Authorization: Bearer $TOKEN" http://localhost/api/assistant/index` → `200` cu `{"documents": 24, "chunks": 41}` pe catalogul din seed (20 de produse + cele 4 fișiere din `online-shop-docs/knowledge/`); `documents` = produsele din catalog + fișierele din `knowledge/`, deci cifrele se schimbă odată cu ele, iar o a doua indexare dă aceleași cifre;
- `POST /api/assistant/ask` cu `{"question": "..."}`: fără `ANTHROPIC_API_KEY` → `503` „The assistant is not configured: ANTHROPIC_API_KEY is missing”, cu cheia → `200` cu `answer` și `sources`;
- `AssistantIT` verde.

## U1–U5 — clientul React

Fiecare ecran stă în `online-shop-client-react/src/features/<feature>/`, cu aceeași formă: `types.ts` · `api.ts` · pagini.

| Ecran | Commit |
|---|---|
| schelet, `lib/api.ts`, componentele shadcn | `8591f0b` |
| U3 login + register, layout | `be401a0` |
| U1 catalog + U2 formular produs | `412666b` |
| U4 coș + comenzi | `8f52d61` |
| U5 asistent | `55a1d57` |
| teste Playwright | `1a2a039` |
| imaginea nginx | `c7fc797` |

**Gata când:** `cd online-shop-client-react && npm ci && npm run lint && npm test && npm run build && npx playwright test` verde; `curl -s -o /dev/null -w '%{http_code}' http://localhost:5173/` → `200`; în browser, http://localhost:5173: catalogul se vede fără cont, „Autentificare” duce la Keycloak și înapoi.

## Ops

| Pas | Commit |
|---|---|
| compose: mysql + api | `e80f3b0` |
| variabilele de securitate și CORS pentru api | `a7810a6` |
| compose: pgvector, ai, client | `76aed66` |
| CI GitHub Actions (api, ai, client) | `ea861a9` |
| CI: jobul `images` construiește fiecare imagine direct din Dockerfile-ul ei (`docker/build-push-action`, amd64 + arm64), fără `docker-compose.build.yaml` | `290a49c` |
| `docker-compose.local.yaml`: doar infrastructura, pentru `api` și `ai` din IDE; nginx cu șablon (`API_UPSTREAM`, `AI_UPSTREAM`) | `cfafb72` |
| nginx rezolvă `api`, `ai`, clientul, Keycloak, `oauth2-proxy` și Grafana la rulare (`resolver 127.0.0.11 valid=10s`, adresele în variabile `set $api_upstream …`): după ce un serviciu e recreat nu mai e nevoie de `nginx -s reload`, iar nginx pornește și cu un upstream încă oprit; în `docker-compose.local.yaml` `api` și `ai` rămân rezolvate la pornire (`local-upstreams.conf.template`), fiindcă `host.docker.internal` vine din `extra_hosts` | `b133131` |
| `restart: unless-stopped` pe toate serviciile persistente (nu pe `tls-placeholder` și `certbot`): stiva revine singură după repornirea serverului sau a motorului Docker; în `docker-compose.local.yaml` se moștenește prin `extends` | `59e81a0` |
| `docker-compose.local.yaml`: nginx nu mai depinde de Grafana (rezolvă la rulare), deci infrastructura se pornește și fără monitorizare (`up -d mysql pgvector keycloak oauth2-proxy nginx`); README: 4 GB RAM minim pentru varianta completă | `59e81a0` |
| nginx, o singură poartă: în `docker-compose.yaml` și în `docker-compose.server.yaml` doar nginx publică porturi (80, 443 pe server; local și 5173, unde nginx servește clientul React, la aceeași adresă ca înainte); MySQL și pgvector nu mai publică 3306 / 5433 (le păstrează `docker-compose.local.yaml`, pentru IDE); rețelele `edge` (nginx și clientul) și `backend` (nginx și restul serviciilor) | `4e7de0a` |
| nginx: limitare de cereri pe `/api/` (`limit_req_zone` în `nginx/templates/edge.conf.template`, pragul din `API_RATE_LIMIT`, rafală de 100), `429` ca `ProblemDetail` | `4e7de0a` |
| nginx: limitare pe asistent și pe MCP: zona `assistant` pe `/api/assistant/` (`limit_req_zone` în `nginx/templates/edge.conf.template`, pragul din `ASSISTANT_RATE_LIMIT`, implicit `20r/m`, rafală de 10, fiindcă fiecare cerere e un apel plătit la Claude) și zona `api` (`API_RATE_LIMIT`, rafală de 100) pe `/mcp`, același `429` ca `ProblemDetail`; streaming-ul MCP rămâne neschimbat (`proxy_buffering off`, `proxy_read_timeout`) | `f367d6c` |
| `X-Request-Id`: nginx îl păstrează pe cel primit (dacă arată a id: litere, cifre, `.`, `_`, `-`, cel mult 64) sau pune `$request_id`, îl trimite la `api` și `ai` și îl întoarce în răspuns; în ambele servicii `RequestIdFilter` îl pune în MDC (`requestId`, afișat în consolă după `[traceId-spanId]`), iar `ShopApiClient` din `ai` îl trimite mai departe la `api` | `819e49f`, `4e7de0a` |

**Gata când:**

- `docker compose up -d --wait` se termină cu cod `0`, iar `docker compose ps` arată `healthy` la `api`, `ai`, Keycloak, MySQL și pgvector (`api` și `ai` au healthcheck pe `/actuator/health`; `nginx` pornește după ele); `curl -s -o /dev/null -w '%{http_code}' http://localhost/api/products` → `200`;
- `docker compose -f docker-compose.local.yaml config -q` → fără erori; cu infrastructura locală pornită și `api` / `ai` din IDE, `curl -s -o /dev/null -w '%{http_code}' http://localhost/api/products` → `200`.
- după `docker compose up -d --force-recreate api ai client` (la fel după un `pull` care aduce imagini noi; serviciile pot primi alte adrese IP), fără `nginx -s reload`, în cel mult ~15 secunde: `curl -s -o /dev/null -w '%{http_code}' http://localhost/api/products` → `200`, `curl -s -o /dev/null -w '%{http_code}' -X POST http://localhost/mcp` → `401` (nu `502`), `probe-mcp.sh` listează uneltele;
- repornire: `docker inspect --format '{{.HostConfig.RestartPolicy.Name}}'` pe fiecare container al stivei → `unless-stopped` (la `tls-placeholder` `no`); după un `kill -9` pe procesul lui `api` sau `nginx` (nu `docker kill`: acela se socotește oprire manuală și nu repornește) containerul revine singur (`docker inspect --format '{{.RestartCount}}'` → `1`) și `curl -s -o /dev/null -w '%{http_code}' http://localhost/api/products` → `200` în cel mult ~15 secunde; după `docker compose stop` și pornirea containerelor de mână, `api` înaintea MySQL, stiva ajunge singură la `200` (`api` e repornit de politica de restart până vine baza);
- `docker compose -f docker-compose.local.yaml up -d --wait mysql pgvector keycloak oauth2-proxy nginx` → cod `0` fără Grafana, Prometheus, Tempo, Loki, Alloy; `curl -s -o /dev/null -w '%{http_code}' http://localhost/realms/online-shop` → `200`;
- o singură poartă: `docker compose ps` arată porturi publicate doar la `nginx` (`80`, `5173`), nu și la `mysql`, `pgvector`, `api`, `ai`, Keycloak, client; `docker network ls` arată `online-shop_edge` și `online-shop_backend`; pe server (`docker-compose.server.yaml`) doar `nginx` cu `80` și `443`; `docker compose -f docker-compose.local.yaml ps` arată `3306` și `5433` publicate la `mysql` și `pgvector`;
- limitare: `curl -s --parallel --parallel-max 50 -o /dev/null -w '%{http_code}\n' 'http://localhost/api/categories?n=[1-600]' | sort | uniq -c` → cam 100 de `200` și restul `429` cu `{"title":"Too Many Requests","status":429,…}` (`Content-Type: application/problem+json`, cu `X-Request-Id`); cu `API_RATE_LIMIT=5r/s docker compose up -d nginx`, o buclă simplă `for i in $(seq 1 250); do curl -s -o /dev/null -w '%{http_code}\n' http://localhost/api/products; done | sort | uniq -c` ajunge și ea la `429`; după câteva secunde `/api/products` → `200`; fără variabilă (`50r/s`) suita e2e și clientul nu produc niciun `429`; `/actuator/health` → `404`, `/api/orders` fără token → `401`;
- limitare pe asistent și MCP: `for i in $(seq 1 16); do curl -s -o /dev/null -w '%{http_code}\n' -X POST http://localhost/api/assistant/ask; done | sort | uniq -c` → 11 × `401` (cererile trec de nginx, aplicația cere token; cu token valid și fără `ANTHROPIC_API_KEY` ar fi `503`) și 5 × `429` (`application/problem+json`, `X-Request-Id`); în același timp `/api/products` → `200` (zonă separată); `curl -s --parallel --parallel-max 50 -o /dev/null -w '%{http_code}\n' -X POST 'http://localhost/mcp?n=[1-600]' | sort | uniq -c` → cam 100 de `401` și restul `429`; sub prag `probe-mcp.sh` listează cele cinci unelte, iar suita e2e nu produce niciun `429` (face 4 cereri la `/api/assistant/`, 6–7 cu `ASSISTANT=real`, și sub 40 la `/mcp`);
- correlation id: `curl -si http://localhost/api/products | grep -i x-request-id` → un id de 32 de caractere; cu `-H 'X-Request-Id: probe-123'` → `probe-123`; linia din logul `api` (`docker compose logs api | grep probe-123`) arată `[…] [probe-123]`; același id apare în logul `ai` pentru o cerere la `ai`, iar un apel de unealtă MCP (`probe-mcp.sh`) arată în logul `api` id-ul primit de `ai`;
- `mvn verify` verde în `online-shop-api` și `online-shop-ai` (`RequestIdFilterTest` în ambele, `ShopApiClientTest` pentru id-ul trimis mai departe).

## Reparații după verificarea cap-coadă

| Ce | Commit |
|---|---|
| secretele JWT și admin doar din env, fără valori implicite | `9642335` |
| fără utilizatorul generat de Spring Security în ambele servicii | `0dabc49` |
| erorile uneltelor MCP raportate o singură dată | `c5666c0` |
| aceeași cheie CORS și același mesaj 401 în ambele servicii | `4fca0eb` |
| 400 curat la parametri invalizi | `d652ede` |
| clientul: produse șterse în comenzi, Playwright pe portul lui | `42abb06` |
| documentul OpenAPI (titlu, versiune, Bearer) + exportul YAML public | `dbbb2ae` |
| `online-shop-docs/openapi.yaml` exportat din API | `eefeb90` |
| răspunsul 500 ca `ProblemDetail` fără mesajul excepției, eroarea logată în span (`trace_id`); `GET /api/admin/orders/{id}` pentru `get_order`; argumentele MCP necunoscute refuzate; scripturile `keycloak/*.sh` idempotente; healthcheck pe `api` și `ai` | `1ca15cc`, `3cf4c9e` |

**Gata când:**

- `mvn verify` verde în `online-shop-api` și `online-shop-ai`;
- eroare neașteptată: `docker compose stop mysql`, apoi `curl -s http://localhost/api/products` → `500` cu `{"detail":"Unexpected server error","status":500,…}` (fără mesajul excepției), iar în logul `api` linia ERROR poartă `[traceId-spanId]` (în Grafana, Loki → „Open trace”); `docker compose start mysql` îl readuce;
- `GET /api/admin/orders/{id}` cu token `ADMIN` → `200` pe comanda oricărui client, cu token `CUSTOMER` → `403`, fără token → `401`, id inexistent → `404`.

## Trecerea pe Keycloak

Conturile și tokenurile trec de la API la Keycloak; magazinul doar verifică tokenul.

| Pas | Commit |
|---|---|
| Keycloak în compose, realm `online-shop` importat (roluri, clienți `online-shop-client` și `online-shop-cli`), `create-admin.sh`, emitentul fix `http://localhost/realms/online-shop` | `0aa7f9f` |
| `online-shop-api` ca resource server: converter `realm_access.roles` → permisiuni, `GET /api/users/me` din token, fără register / login / parole | `1ca15cc` |
| migrarea `V6__move_accounts_to_keycloak.sql`: coș și comenzi legate de `sub`, `users` dispare; teste cu token real din Keycloak în Testcontainers | `1ca15cc` |
| `online-shop-ai` ca resource server, `probe-mcp.sh` cu token Keycloak | `3cf4c9e`, `0aa7f9f` |
| nginx ca intrare unică pe portul 80 (`online-shop-ops/nginx/templates/default.conf.template`, căi păstrate): `api`, `ai` și Keycloak fără porturi pe gazdă, Keycloak cu `KC_HOSTNAME=http://localhost` și `KC_PROXY_HEADERS=xforwarded`, `server.forward-headers-strategy: framework` în API | `0aa7f9f` |
| MCP, realm: clientul `online-shop-mcp` cu un rol pe unealtă (`products.search`, `products.read`, `categories.list`, `orders.read-own`, `orders.read`) compuse în `CUSTOMER` / `ADMIN`, scope-ul `mcp` (audiență + roluri în `resource_access.online-shop-mcp.roles`), clientul public `online-shop-mcp-client`; `add-mcp-permissions.sh` pentru volume existente | `0aa7f9f` |
| MCP, `online-shop-ai`: audiența validată doar pe `/mcp`, `@PreAuthorize` pe fiecare unealtă, `tools/list` filtrat, „Access denied: missing permission …”, erori de protocol fără stack trace | `3cf4c9e` |
| MCP, descoperire: `/.well-known/oauth-protected-resource` (RFC 9728), `WWW-Authenticate` cu `resource_metadata`, rutele `/.well-known/` în nginx, `probe-mcp.sh` și `.mcp.json` cu OAuth | `3cf4c9e`, `0aa7f9f` |
| Swagger doar prin Keycloak: `oauth2-proxy` în compose (clientul confidențial `online-shop-docs`, doar rolul `ADMIN`, secretele din `.env`) și `auth_request` în nginx pentru `/swagger-ui` și `/v3/api-docs`; în `api` rutele de documentație cer `API_DOCS_READ` (rolul `ADMIN`), nginx trimite tokenul adminului; schema OAuth2 cu PKCE și clientul public `online-shop-swagger` pentru „Authorize”; `add-docs-client.sh` pentru volume existente | `0aa7f9f`, `1ca15cc` |

**Gata când:**

- Keycloak, realm: `curl -s http://localhost/realms/online-shop/.well-known/openid-configuration | jq -r .issuer` → `http://localhost/realms/online-shop`; `curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $TOKEN" http://localhost/api/users/me` → `200`;
- `api` și `ai` ca resource server: `curl -s -o /dev/null -w '%{http_code}' http://localhost/api/orders` fără token → `401`; tokenul cu `scope=mcp` merge pe `/mcp` (`probe-mcp.sh` listează uneltele), iar un token fără scope-ul `mcp` pe `/mcp` → `401` cu `WWW-Authenticate` care conține `resource_metadata`;
- migrarea V6, pe o bază MySQL cu date vechi: `api` pornește (`docker compose ps` → `healthy`) și `GET /api/admin/orders` arată comenzile vechi, cu `customerEmail` păstrat;
- nginx: `curl -s -o /dev/null -w '%{http_code}' http://localhost/actuator/prometheus` → `404`, la fel `/actuator`, `/metrics`, `/nonexistent`, `/V3/api-docs`; doar `curl -s http://localhost/` (`200`) listează căile; `docker compose ps` nu arată porturi publicate pentru `api`, `ai`, `keycloak`;
- MCP cu permisiuni: `probe-mcp.sh` ca `CUSTOMER` listează 4 unelte, ca `ADMIN` 5; `get_order` apelat de un `CUSTOMER` → `isError: true` cu „Access denied: missing permission orders.read”; `get_order` ca `ADMIN` pe comanda altui client → comanda; `search_products {"query":"monitor"}` → `isError: true` cu „property 'query' is not defined in the schema”; `curl -s http://localhost/.well-known/oauth-protected-resource | jq -r .resource` → `http://localhost/mcp`;
- Swagger protejat: `curl -s -o /dev/null -w '%{http_code} %{redirect_url}' http://localhost/swagger-ui.html` → `302 http://localhost/oauth2/start?rd=/swagger-ui.html`; după login ca `ADMIN` pe http://localhost/swagger-ui.html se vede Swagger UI, ca `CUSTOMER` pagina 403 cu linkul „Sign in with another account”;
- scripturile `keycloak/add-mcp-permissions.sh`, `add-docs-client.sh`, `add-grafana-client.sh` rulate de trei ori la rând (pe realm proaspăt importat și pe unul vechi) → cod `0` de fiecare dată și aceeași stare.

## Monitorizare

Metrici, trace-uri și loguri într-un singur Grafana, cu login prin Keycloak.

| Pas | Commit |
|---|---|
| `api` și `ai`: `/actuator/prometheus` (deschis în rețeaua compose, nerutat de nginx), metrici Micrometer cu eticheta `application` și histograme pentru cereri HTTP | `1ca15cc`, `3cf4c9e` |
| `api` și `ai`: trace-uri OpenTelemetry prin OTLP (`spring-boot-starter-opentelemetry`), propagare W3C, `ShopApiClient` ca span copil, fără observații pentru `/actuator` și Spring Security | `1ca15cc`, `3cf4c9e` |
| `api` și `ai`: loguri prin OTLP (`OpenTelemetryAppender`) cu `trace_id` și `span_id`; `TELEMETRY_ENABLED`, `OTLP_ENDPOINT`, `TRACING_SAMPLING_PROBABILITY` | `1ca15cc`, `3cf4c9e` |
| compose: Prometheus, Alloy, Tempo, Loki, Grafana (taguri fixe, limite de memorie, retenție de 2 zile), configurile în `online-shop-ops/{prometheus,alloy,tempo,loki,grafana}/`, fără porturi pe gazdă | `a6dbb3d`, `0aa7f9f` |
| Grafana la `/grafana/` prin nginx, login prin Keycloak (clientul `online-shop-grafana`, rolul `ADMIN` → `Admin`), `add-grafana-client.sh` pentru volume existente | `a6dbb3d`, `0aa7f9f` |
| Grafana: surse de date provizionate cu legăturile dintre ele (exemplars, log → trace, trace → log și metrică) și dashboard-ul „Online Shop - servicii” | `a6dbb3d` |

**Gata când:**

- `docker compose exec -T prometheus wget -qO- 'http://localhost:9090/api/v1/query?query=up'` (din `online-shop-ops`, merge cu orice nume de proiect compose) → toate seriile cu valoarea `"1"` (inclusiv jobul `online-shop`, adică `api` și `ai`); `curl -s -o /dev/null -w '%{http_code}' http://localhost/actuator/prometheus` → `404`;
- după `curl http://localhost/api/products`, trace-ul cererii apare în Tempo, iar logul ei în Loki cu `trace_id` și `span_id` (vezi README, „Cum urmărești o cerere”);
- Grafana: `curl -s -o /dev/null -w '%{http_code} %{redirect_url}' http://localhost/grafana/` → `302` către `/grafana/login`, apoi către Keycloak; după login ca `ADMIN` se vede dashboard-ul „Online Shop - servicii”, ca `CUSTOMER` apare „IdP did not return a role attribute”;
- `bash online-shop-ops/keycloak/add-grafana-client.sh` de trei ori → cod `0` de fiecare dată.

## Pe un server cu HTTPS

| Pas | Commit |
|---|---|
| `docker-compose.server.yaml`: adresele publice (`PUBLIC_HOST`, `REACT_HOST`), nginx pe 443 cu host separat pentru client, `/admin` și `master` refuzate, fără porturi publicate pentru MySQL, pgvector și client | `cfafb72` |
| certificate Let's Encrypt: `certificate.sh obtain` / `renew` (certbot, webroot), certificat de pornire self-signed (`tls-placeholder`), `--staging` pentru probe | `cfafb72` |
| `keycloak/set-public-urls.sh` (redirect URIs, web origins, post-logout pe adresele publice), `init-env.sh` (`.env` cu secrete generate) | `0aa7f9f` |
| antete de securitate pe hosturile din varianta de server (`Strict-Transport-Security`, `X-Frame-Options`, `X-Content-Type-Options`, `Referrer-Policy`, cu `always`, fără dubluri cu cele ale `api`, `ai`, Keycloak și Grafana; paginile de iframe ale Keycloak rămân fără `X-Frame-Options`): `security-headers.conf.template` și `map`-urile din `server.conf.template`; în ambele variante doar `/` răspunde cu lista căilor, restul 404 | `59e81a0` |
| `certificate.sh renew` fără așteptarea aleatorie (`--no-random-sleep-on-renew`), cu argumentele trecute la certbot (`renew --dry-run`) | `59e81a0` |

**Gata când** (pe server, cu `bash init-env.sh <ip> <email>` și pașii din README, „Pe un server cu HTTPS”):

- `docker compose config -q` → fără erori; `docker compose up -d --wait` → cod `0`, `docker compose ps` arată publicate doar `80` și `443`;
- `curl -sI http://shop.<ip-cu-liniuțe>.sslip.io/api/products` → `301` către `https://`; `curl -s https://shop.…/realms/online-shop/.well-known/openid-configuration | jq -r .issuer` → `https://shop.…/realms/online-shop`; `https://shop.…/api/products` → `200`; `https://shop.…/admin/` și `/realms/master` → `404`;
- `bash certificate.sh obtain` → „nginx reloaded”, iar `echo | openssl s_client -connect shop.…:443 -servername shop.… | openssl x509 -noout -issuer` → emitentul Let's Encrypt; `bash keycloak/set-public-urls.sh` de trei ori → cod `0` și același rezultat;
- antete: `curl -sI https://react.… | grep -iE '^(strict-transport|x-frame|x-content-type|referrer)'` → fiecare antet o singură dată (la fel pe `/config.json` și pe o cale inexistentă); `curl -sI https://shop.…/api/products` → antetele de la `api` (`X-Frame-Options: DENY`), fără dubluri, iar `Referrer-Policy` de la nginx; `https://shop.…/actuator`, `/metrics`, `/nonexistent` → `404`, `https://shop.…/` → `200`; `curl -sI https://shop.…/realms/online-shop/protocol/openid-connect/login-status-iframe.html` → fără `X-Frame-Options`;
- `bash certificate.sh renew --dry-run` se termină fără așteptare (`Congratulations, all simulated renewals succeeded` după `obtain`);
- `https://react.…`: `config.json` cu adresele `https://shop.…`, login prin Keycloak și înapoi, catalogul se vede, reîncărcarea paginii păstrează sesiunea (silent check-sso, consola fără erori de `frame-ancestors` / `X-Frame-Options`), „Ieși din cont” încheie sesiunea; `https://shop.…/swagger-ui.html` → 302 către `/oauth2/start`, apoi Keycloak pe adresa publică; `probe-mcp.sh` cu `KEYCLOAK_URL=https://shop.…` și `MCP_URL=https://shop.…/mcp` → cele cinci unelte.

## Suita cap-coadă (`online-shop-e2e`)

| Pas | Commit |
|---|---|
| Playwright + TypeScript pe stiva reală (Keycloak real), pe orice țintă: `react`, `ui` (Swagger, Grafana, cookie-uri), `api` (MCP, reguli de acces, expunere); conturi și produse `e2e-…`, șterse la final; teste doar-https sărite pe `http://localhost` | `5fd4b0d` |

**Gata când:** `cd online-shop-e2e && npm ci && npm run lint && npm run type-check` verzi; cu stiva pornită și `ADMIN_EMAIL` / `ADMIN_PASSWORD` setate, `npm test` → 122 de teste trecute și 8 sărite (3 asistent cu `ASSISTANT=off`, 5 doar-https) în aproximativ 45 de secunde; `SHOP_URL=https://shop.<ip-cu-liniuțe>.sslip.io` (și cele trei hosturi) rulează și testele doar-https (README, „Testele cap-coadă”).
