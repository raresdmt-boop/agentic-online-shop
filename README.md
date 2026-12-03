# online-shop

Magazin online complet: API Spring Boot, serviciu AI (server MCP + asistent RAG) și un client React.

| Folder | Ce e | Port |
|---|---|---|
| `online-shop-api/` | Spring Boot 4.1, Java 21, MySQL, Flyway, resource server Keycloak | 8080 (în rețeaua compose) |
| `online-shop-ai/` | Spring AI: server MCP + asistent RAG pe pgvector, Claude | 8081 (în rețeaua compose) |
| `online-shop-client-react/` | React + Vite + TypeScript + Tailwind + shadcn | 5173 |
| `online-shop-ops/` | docker compose cu tot sistemul (nginx, Keycloak, monitorizare) și realm-ul importat; un compose doar cu infrastructura, pentru `api` și `ai` din IDE; o suprapunere pentru un server cu HTTPS | 80 (443 pe server) |
| `online-shop-docs/` | contractul API, features, documentele asistentului | — |

## Pornire

Cerințe: Docker cu Compose v2.24 sau mai nou și `openssl`. Din `online-shop-ops`:

```bash
bash init-env.sh
docker compose up -d --wait
```

`init-env.sh` creează `.env` din `.env.example` și generează parolele (MySQL root, pgvector, contul de administrare Keycloak) și cele trei secrete (`DOCS_CLIENT_SECRET`, `DOCS_COOKIE_SECRET`, `GRAFANA_CLIENT_SECRET`); nu suprascrie un `.env` existent (vezi mai jos ce faci cu unul vechi). Fără ele compose-ul refuză să pornească. Manual, același lucru: `cp .env.example .env`, apoi înlocuiești fiecare `<…>` (parolele cu `openssl rand -hex 16`, secretele cu comenzile din comentariile `.env.example`). `.env` nu intră în repo.

Dacă `.env` există deja, scriptul se oprește cu `<cale>/.env already exists, not overwriting it …` și nu modifică nimic: acolo stau parolele stivei, iar un `.env` nou ar schimba parolele fără ca volumele existente (MySQL, pgvector, Keycloak) să le știe. Dacă vrei un `.env` nou, muți întâi pe cel vechi (`mv .env .env.vechi`) sau îl ștergi; dacă stiva a pornit deja cu el, pe volume rămân parolele vechi, deci pornești de la zero (`docker compose down -v` șterge și datele) sau păstrezi `.env`-ul.

`docker compose up -d` singur revine imediat ce containerele sunt create, înainte ca `api` și `ai` să răspundă (la prima pornire `ai` descarcă modelul de embeddings, câteva minute). `--wait` așteaptă ca serviciile cu healthcheck să fie sănătoase: `api` și `ai` (`/actuator/health`, verificat cu `curl` din imagine) și Keycloak; `nginx` pornește abia după ele, deci comanda se termină când intrarea `http://localhost` merge. Starea: `docker compose ps` (coloana `STATUS` arată `healthy`).

Toate serviciile persistente au `restart: unless-stopped`: după o repornire a serverului (sau a motorului Docker) containerele pornesc singure, fără `docker compose up -d`; un container oprit de mână (`docker compose stop`, `docker stop`, și `docker kill`) rămâne oprit până îl pornești. La repornirea motorului ordinea din `depends_on` nu se aplică, dar stiva ajunge singură în starea bună: `api` și `ai` ies cu eroare cât timp MySQL, respectiv pgvector, nu răspund și sunt repornite de politica de restart până vin bazele (probat: pornite primele, fără baze, repetă pornirea și răspund `200` la câteva secunde după ce bazele sunt sus); nginx rezolvă numele la rulare (vezi mai jos), deci răspunde `502` pe rutele unui serviciu încă oprit și `200` imediat ce acesta revine; healthcheck-urile folosesc doar `docker compose up --wait` și `depends_on`, nu repornesc nimic. `tls-placeholder` (rulează o dată) și `certbot` (profilul `tools`) nu se repornesc.

Backend-ul are o singură intrare, nginx pe portul 80 (`online-shop-ops/nginx/templates/`: `default.conf.template` e serverul, `backend.conf.template` rutele lui; căile nu se taie): `/api/` către API, `/api/assistant/`, `/mcp` și `/.well-known/oauth-protected-resource` către serviciul AI, `/swagger-ui.html` și `/v3/api-docs` către API doar după autentificarea la Keycloak (prin `oauth2-proxy`, vezi „Swagger”), `/oauth2/` către `oauth2-proxy`, `/grafana/` către Grafana (doar `ADMIN`, vezi „Monitorizare”), `/realms/`, `/resources/`, `/admin/` și `/.well-known/oauth-authorization-server` către Keycloak; doar `/` răspunde cu lista căilor, orice altă cale (inclusiv `/actuator/`, `/metrics`, `/V3/api-docs`) dă 404. Adresele `api` și `ai` vin din variabilele `API_UPSTREAM` și `AI_UPSTREAM` ale serviciului `nginx`. nginx rezolvă numele serviciilor la rulare, prin DNS-ul Docker (`resolver 127.0.0.11 valid=10s`, adresele ținute în variabile: `set $api_upstream …; proxy_pass $api_upstream;`), nu o singură dată la pornire: un serviciu recreat primește alt IP și nginx îl găsește în cel mult 10 secunde, fără reload, iar nginx pornește și dacă un serviciu nu e încă sus (cererile către el dau 502 până apare). nginx e singurul serviciu care publică porturi pe gazdă (`docker compose ps`): 80 și 5173 (nginx servește clientul React pe 5173, la aceeași adresă ca înainte); `api`, `ai`, Keycloak, `oauth2-proxy`, monitorizarea, MySQL și pgvector nu publică nimic (3306 și 5433 le publică doar `docker-compose.local.yaml`, pentru IDE). Serviciile sunt pe două rețele: `edge` (nginx și clientul) și `backend` (nginx și restul); clientul nu ajunge la baze sau la `api` din rețea, doar browserul îi cheamă prin nginx.

nginx limitează cererile pe adresă IP, cu două zone `limit_req_zone` în `nginx/templates/edge.conf.template`. Zona `api` acoperă `/api/` și `/mcp`: rata din variabila `API_RATE_LIMIT` (implicit `50r/s`, în `.env`), plus o rafală de 100. Zona `assistant` acoperă `/api/assistant/`, fiindcă fiecare cerere e un apel plătit la Claude: rata din `ASSISTANT_RATE_LIMIT` (implicit `20r/m`), plus o rafală de 10. Peste prag răspunsul e `429` cu `ProblemDetail` (`"title":"Too Many Requests"`). Pragul `api` e larg: suita e2e și clientul nu îl ating. Limita nu acoperă paginile Keycloak (`/realms/`, deci nici crearea de conturi).

Fiecare cerere primește un id de corelare: nginx păstrează antetul `X-Request-Id` primit (doar litere, cifre, `.`, `_`, `-`, cel mult 64 de caractere) sau pune `$request_id`, îl trimite la `api` și `ai` și îl întoarce în răspuns (și pe `429`, `404`). În ambele servicii `RequestIdFilter` îl pune în MDC (`requestId`), iar consola îl arată după `[traceId-spanId]`; `ai` îl trimite mai departe când cheamă `api`. `docker compose logs api | grep <id>` găsește toate liniile unei cereri.

Imaginile `api`, `ai` și `client` vin din Docker Hub (`bogdandanielioan/agentic-online-shop-*`), iar `oauth2-proxy`, Prometheus, Grafana, Tempo, Loki și Alloy din registrele oficiale, cu taguri fixe; compose-ul nu construiește nimic.

`KEYCLOAK_ADMIN` și `KEYCLOAK_ADMIN_PASSWORD` sunt contul de administrare al consolei Keycloak (http://localhost/admin/). `ANTHROPIC_API_KEY` poate rămâne goală: magazinul și serverul MCP merg, doar asistentul răspunde cu 503.

Conturile stau în Keycloak, realm `online-shop` (importat din `online-shop-ops/keycloak/online-shop-realm.json`, fără utilizatori; importul se face doar când realm-ul nu există, deci pe un volum Keycloak vechi vezi „Serverul MCP: permisiuni”):

- clienții se înregistrează singuri, pe pagina de înregistrare a Keycloak (butonul de login din client), și primesc rolul `CUSTOMER`;
- adminul se creează cu scriptul (din `online-shop-ops`, cu stiva pornită):

```bash
bash create-admin.sh <email> <parola> "<nume complet>"
```

Verificare: http://localhost:5173 (client React), http://localhost/realms/online-shop (Keycloak), http://localhost/swagger-ui.html (documentația API, doar pentru `ADMIN`, vezi „Swagger”), http://localhost/grafana/ (monitorizarea, doar pentru `ADMIN`, vezi „Monitorizare”), http://localhost/ (lista căilor din nginx). Adresa publică a Keycloak este `http://localhost`, deci emitentul tokenurilor este `http://localhost/realms/online-shop`; cheile de semnare le citesc `api` și `ai` direct din rețeaua compose.

Rulezi `api` sau `ai` din IDE: vezi „Dezvoltare locală”.

## Pe un server cu HTTPS

`docker-compose.server.yaml` se suprapune peste `docker-compose.yaml` și pune magazinul pe o adresă publică, cu certificat Let's Encrypt. Fără nume de domeniu propriu, cu sslip.io: `shop.13-63-154-151.sslip.io` rezolvă la `13.63.154.151` (DNS fără configurare). Patru nume, toate prin același nginx, pe 443:

| Nume | Ce servește |
|---|---|
| `shop.<ip-cu-liniuțe>.sslip.io` | `/api/`, `/api/assistant/`, `/mcp`, `/.well-known/`, `/realms/`, `/swagger-ui.html`, `/grafana/` (ca în varianta locală) |
| `react.<ip-cu-liniuțe>.sslip.io` | clientul React |

Diferențele față de varianta locală (`http://localhost`, rămasă implicită și neschimbată):

- portul 80 răspunde doar provocării ACME (`/.well-known/acme-challenge/`) și redirectează la https; orice alt nume sau adresa goală a IP-ului primește conexiune închisă;
- Keycloak are `KC_HOSTNAME=https://shop…`, deci emitentul tokenurilor (`iss`), `KEYCLOAK_ISSUER_URI`, `MCP_RESOURCE_URI`, linkul „Authorize” din Swagger, `redirect` și cookie-ul `Secure` din `oauth2-proxy` și `root_url` din Grafana sunt pe adresa publică; cheile de semnare rămân pe rețeaua compose (`KEYCLOAK_JWK_SET_URI`);
- CORS al `api` și `ai` primește originea publică (`https://react…`), nu valoarea din `.env`;
- clientul nu își publică portul (5173); nginx îl servește pe hostul lui, iar `config.json` îl pune compose-ul (adresele publice), fără să modifice imaginile;
- consola de administrare Keycloak (`/admin`) și realm-ul `master` (`/realms/master`) dau 404 din internet; administrarea merge de pe server, prin `docker compose exec keycloak /opt/keycloak/bin/kcadm.sh` (la fel scripturile din `keycloak/`);
- MySQL și pgvector nu publică porturi;
- nginx pune, pe `https://shop…` și `https://react…`, pe fiecare răspuns (și 404, 301, 302, răspunsurile proxiate, cu `always`), patru antete de securitate: `Strict-Transport-Security: max-age=31536000; includeSubDomains`, `X-Frame-Options: SAMEORIGIN`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`. Fiecare apare o singură dată: nginx îl adaugă doar dacă serviciul din spate nu l-a trimis deja (`map` pe `$upstream_http_…` în `server.conf.template`, antetele în `security-headers.conf.template`, inclus în fiecare server de pe 443). Rămân deci ale serviciilor: `X-Frame-Options: DENY` și `Strict-Transport-Security` de la `api`/`ai`, `X-Frame-Options: SAMEORIGIN` și `Referrer-Policy: no-referrer` de la Keycloak, `X-Frame-Options: deny` de la Grafana. Paginile pe care Keycloak le trimite fără `X-Frame-Options` ca să poată fi încărcate în iframe-ul clienților (`login-status-iframe.html` și `3p-cookies/` din `/realms/<realm>/protocol/openid-connect/`) rămân fără el, nginx nu le adaugă unul. `silent-check-sso.html` al clienților e același-origin cu clientul, deci `SAMEORIGIN` nu îl blochează. HSTS există doar pe 443 (varianta locală pe `http://localhost` nu primește antetele nginx). Capcană la modificări: un `add_header` pus într-un `location` din aceste servere anulează antetele de la nivelul `server`; antetele noi se adaugă în `security-headers.conf.template`.

Security Group (EC2), intrări: `22/tcp` (SSH, doar de la IP-ul tău), `80/tcp` și `443/tcp` (de oriunde). Nimic altceva: nici 8180, 3306, 5433, 5173.

Pașii, pe un Ubuntu cu Docker instalat (`get.docker.com`), pentru IP-ul `13.63.154.151` (aceeași ordine pentru orice IP; folosește un Elastic IP, vezi „Capcane”):

```bash
git clone <adresa-repo> online-shop && cd online-shop/online-shop-ops

bash init-env.sh 13.63.154.151 <email-pentru-letsencrypt>   # sau "" fără email
nano .env

docker compose up -d --wait

bash certificate.sh obtain
bash keycloak/set-public-urls.sh
bash create-admin.sh <email-admin> <parola-admin> "<nume complet>"
```

1. `init-env.sh <ip> <email>` creează `.env` (emailul e opțional: cu `""` rămâne `CERTBOT_EMAIL=` gol; fără el Let's Encrypt nu îți trimite avertismente de expirare; dacă `.env` există deja, scriptul refuză, vezi „Pornire”): parolele și secretele generate, `COMPOSE_FILE=docker-compose.yaml:docker-compose.server.yaml` (de aici `docker compose` știe de ambele fișiere, în toate comenzile de mai jos), `PUBLIC_HOST=shop.13-63-154-151.sslip.io`, `REACT_HOST`, `CERTBOT_EMAIL` (contactul Let's Encrypt, opțional) și `CERTBOT_STAGING=0`. Fără `.env` și fără `COMPOSE_FILE` poți rula la fel cu `docker compose -f docker-compose.yaml -f docker-compose.server.yaml …`. În `.env` completezi, dacă vrei asistentul, `ANTHROPIC_API_KEY`. Pentru o probă fără limitele Let's Encrypt pui `CERTBOT_STAGING=1` (certificatul nu e încrezut de browsere; apoi `CERTBOT_STAGING=0` și rulezi din nou `certificate.sh obtain`).
2. `docker compose up -d --wait` pornește tot (vezi „Pornire”). Serviciul unic `tls-placeholder` pune un certificat self-signed de 30 de zile în volumul `tls`, ca nginx să poată porni înainte să existe certificatul real; până la pasul 3 browserul avertizează.
3. `certificate.sh obtain` (cu `CERTBOT_EMAIL` gol folosește `--register-unsafely-without-email`, altfel `--email`) cere un singur certificat pentru cele patru nume (certbot în container, metoda webroot, provocarea trece prin nginx pe portul 80), îl copiază în volumul `tls` și reîncarcă nginx. Cere ca DNS-ul sslip.io să rezolve (automat) și ca 80 să fie deschis în Security Group.
4. `set-public-urls.sh` pune în Keycloak adresele publice (redirect URIs, web origins, post-logout) pe clienții `online-shop-client`, `-docs`, `-swagger`, `-grafana`, `-mcp-client` (la `-mcp-client` rămân și bucla locală `http://localhost/*` și `http://127.0.0.1/*`, pentru Claude Code de pe laptop). Se poate rula de câte ori vrei.
5. `create-admin.sh` creează primul administrator.

Reînnoirea (certificatul ține 90 de zile): `bash certificate.sh renew` reînnoiește ce trebuie și reîncarcă nginx (fără așteptarea aleatorie pe care certbot o adaugă când nu are terminal: scriptul trimite `--no-random-sleep-on-renew`; orice argument în plus ajunge la certbot, deci `bash certificate.sh renew --dry-run` e proba fără consum din limitele Let's Encrypt și nu schimbă certificatul) (contul Let's Encrypt, cu sau fără email, e cel creat la `obtain`; `renew` nu mai cere emailul). Fără cron certificatul expiră, iar fără email nu primești nici avertismentul. Rândul de cron, săptămânal (`crontab -e`, utilizatorul care rulează Docker):

```bash
0 3 * * 1 cd /home/ubuntu/online-shop/online-shop-ops && bash certificate.sh renew >> /var/log/online-shop-renew.log 2>&1
```

Verificare, de pe orice mașină (înlocuiești hostul):

```bash
S=shop.13-63-154-151.sslip.io
curl -sI http://$S/api/products | head -n 3
curl -s https://$S/realms/online-shop/.well-known/openid-configuration | jq -r .issuer
curl -s -o /dev/null -w '%{http_code}\n' https://$S/api/products
curl -s -o /dev/null -w '%{http_code}\n' https://$S/admin/
curl -s -o /dev/null -w '%{http_code}\n' https://$S/realms/master
curl -sI https://$S/swagger-ui.html | grep -i '^location'
curl -s https://react.13-63-154-151.sslip.io/config.json
curl -sI https://react.13-63-154-151.sslip.io/ | grep -iE '^(strict-transport|x-frame|x-content-type|referrer)'
curl -s -o /dev/null -w '%{http_code}\n' https://$S/actuator
TOKEN=$(curl -s -d grant_type=password -d client_id=online-shop-cli \
  --data-urlencode "username=<email-admin>" --data-urlencode "password=<parola-admin>" \
  https://$S/realms/online-shop/protocol/openid-connect/token | jq -r .access_token)
curl -s -H "Authorization: Bearer $TOKEN" https://$S/api/users/me
SHOP_EMAIL=<email-admin> SHOP_PASSWORD=<parola-admin> KEYCLOAK_URL=https://$S MCP_URL=https://$S/mcp bash probe-mcp.sh
```

Rezultate așteptate: `301` către `https://…/api/products`; emitentul `https://shop.13-63-154-151.sslip.io/realms/online-shop`; `200`; `404`; `404`; `location: https://…/oauth2/start?rd=/swagger-ui.html`; `config.json` cu adresele `https://shop…`; cele patru antete de securitate, fiecare o dată; `404` la `/actuator`; `/api/users/me` cu rolurile `ADMIN`; cele cinci unelte MCP. Apoi, în browser: `https://react.13-63-154-151.sslip.io`, butonul „Autentificare”.

Ce e public pe un astfel de server:

- catalogul (`GET /api/products`, `/api/categories`) fără cont;
- înregistrarea de clienți (cerința modelului): oricine își poate crea un cont `CUSTOMER` pe pagina Keycloak, fără aprobare, și cu el poate folosi coșul, comenzile, asistentul (`/api/assistant/ask`: fiecare apel e plătit din `ANTHROPIC_API_KEY`, dacă e setată) și serverul MCP;
- paginile de login ale Keycloak (`/realms/online-shop/…`); realm-ul `master` și consola `/admin` nu;
- Swagger și Grafana cer cont `ADMIN`; `/actuator/` nu e rutat;
- limitarea numărului de cereri (nginx) acoperă `/api/`, `/mcp` (`API_RATE_LIMIT`) și `/api/assistant/` (`ASSISTANT_RATE_LIMIT`, `20r/m` pe adresă IP); nu există pe crearea de conturi (paginile Keycloak): un server ținut pornit mult timp, cu cheia Anthropic setată, poate primi apeluri plătite de la oricine și-a făcut un cont, cel mult cele permise de limită de la fiecare adresă IP;
- numele hosturilor ajung în jurnalele publice de transparență ale certificatelor (Let's Encrypt).

Pentru un server ținut pornit, oprești înregistrarea în realm (conturile existente merg în continuare, pagina de login nu mai arată „Register”, iar `/registrations` răspunde 400). De pe server, din `online-shop-ops`:

```bash
set -a; . ./.env; set +a
KCADM="docker compose exec -T keycloak /opt/keycloak/bin/kcadm.sh"
$KCADM config credentials --server http://localhost:8180 --realm master --user "$KEYCLOAK_ADMIN" --password "$KEYCLOAK_ADMIN_PASSWORD"
$KCADM update realms/online-shop -s registrationAllowed=false
```

Se reface cu `-s registrationAllowed=true`. Conturile noi le creezi apoi tu, cu `create-admin.sh` (rol `ADMIN`) sau din `kcadm.sh create users`. Alternativ: oprești `ai` (`docker compose stop ai`) sau lași `ANTHROPIC_API_KEY` gol, ca asistentul să răspundă 503.

Capcane:

- IP-ul public al unei instanțe EC2 fără Elastic IP se schimbă la oprire și pornire, iar numele sslip.io se schimbă odată cu el: certificatul vechi e pe numele vechi, deci numele și certificatul trebuie refăcute. Pe un IP nou: `.env` nou (mută-l pe cel vechi, apoi `init-env.sh <ip-nou> <email>`; la nevoie îi copiezi parolele, ca volumele existente să le recunoască, sau pornești de la zero), `docker volume rm online-shop_tls online-shop_letsencrypt`, `docker compose up -d --wait`, `certificate.sh obtain`, `set-public-urls.sh`; tokenurile vechi nu mai merg (alt emitent). Cu Elastic IP nu se schimbă nimic.
- Let's Encrypt limitează cererile pe nume (câteva certificate pe săptămână): probele cu `CERTBOT_STAGING=1`.
- Imaginile se trag din Docker Hub, deci trebuie publicate (amd64) cu modificările de mai sus înainte de pornirea pe server.
- Keycloak rulează `start-dev` (ca în varianta locală): potrivit pentru o demonstrație, nu pentru producție.

## Monitorizare

Telemetria are trei semnale (metrici, trace-uri, loguri), toate se văd într-un singur loc, Grafana:

| Unealtă | Ce face | Versiune |
|---|---|---|
| Micrometer + `/actuator/prometheus` | `api` și `ai` expun metricile (cereri HTTP, JVM, pool-ul de conexiuni) în formatul Prometheus | — |
| OpenTelemetry (`spring-boot-starter-opentelemetry`) | `api` și `ai` creează trace-uri (cerere HTTP, apelul `ai` → `api`, interogări pgvector) și le trimit prin OTLP; contextul trece între servicii prin antetul W3C `traceparent` | — |
| Prometheus | citește metricile de la `api` și `ai` la 15 secunde, păstrează 2 zile | v3.16.0 |
| Alloy | primește prin OTLP trace-urile și logurile și le trimite mai departe, trace-urile la Tempo și logurile la Loki | v1.22.0 |
| Tempo | stochează trace-urile (48 de ore) | 2.10.10 |
| Loki | stochează logurile (48 de ore) | 3.7.11 |
| Grafana | interfața: dashboard, Explore, legăturile dintre semnale | 13.3.2 |

Grafana: http://localhost/grafana/. Intri doar prin Keycloak (clientul confidențial `online-shop-grafana`, secretul `GRAFANA_CLIENT_SECRET` din `.env`): fără sesiune `/grafana/` răspunde 302 la `/grafana/login`, care duce la login-ul Keycloak (`/grafana/login/generic_oauth`, apoi `/realms/online-shop/…`); un cont cu rolul `ADMIN` intră ca `Admin`, orice alt cont (de exemplu `CUSTOMER`) primește „IdP did not return a role attribute” și nu intră. Formularul de login al Grafana și contul `admin` implicit sunt oprite: Keycloak e singurul loc cu conturi, ca la restul sistemului. Prometheus, Tempo, Loki și Alloy nu au porturi pe gazdă; se văd doar din Grafana (sursele de date sunt provizionate din `online-shop-ops/grafana/provisioning/`). `/actuator/prometheus` e deschis în rețeaua compose (Prometheus îl citește fără token), dar nginx nu îl rutează: `http://localhost/actuator/prometheus` dă 404.

Cum urmărești o cerere, de la un semnal la altul:

1. Fă o cerere (`curl http://localhost/api/products`) și deschide dashboard-ul „Online Shop - servicii” (rată de cereri, erori 5xx, latență p95 pe rută, JVM, pool-ul Hikari, loguri). Alege serviciul din lista de sus.
2. Metrică → trace: pe panoul „Latență p95 pe rută” punctele (exemplars) sunt cereri reale; click pe un punct duce la trace-ul cererii în Tempo.
3. Log → trace: în Explore, sursa Loki, `{service_name="online-shop-api"}`; deschizi o linie de log și, la câmpul `trace_id`, butonul „Open trace” deschide trace-ul ei.
4. Trace → log și metrică: deschizi un span din trace; butonul „Related logs” arată logurile aceluiași trace (filtrate pe `trace_id`), iar „Request rate” și „Latency p95” deschid metricile serviciului în Prometheus.

Cererea `ai` → `api` (de exemplu un apel de unealtă MCP) apare ca un singur trace cu span-uri din ambele servicii: spanul `http get` al clientului din `ai` e părintele spanului `http get /api/products` din `api`.

Loguri: aplicațiile trimit logurile prin OTLP către Alloy (`OpenTelemetryAppender` din Logback), nu prin fișiere sau prin stdout. Același mecanism merge când serviciul rulează în container (`OTLP_ENDPOINT=http://alloy:4318`) și când rulează din IDE (`http://127.0.0.1:4318`, port publicat de compose-ul local). Fiecare înregistrare poartă `trace_id` și `span_id`; consola rămâne text citibil, cu `[traceId-spanId] [requestId]`.

Configurare (variabile de mediu, aceleași în container și în IDE):

| Variabilă | Implicit | Ce face |
|---|---|---|
| `TELEMETRY_ENABLED` | `false` | `true` pornește exportul de trace-uri și loguri prin OTLP; fără el aplicația nu încearcă nicio conexiune (testele și `mvn verify` nu au nevoie de colector) |
| `OTLP_ENDPOINT` | `http://127.0.0.1:4318` | adresa Alloy (în compose: `http://alloy:4318`) |
| `TRACING_SAMPLING_PROBABILITY` | `1.0` | fracția de cereri urmărite (`0.1` = 10%) |

Metricile merg oricum (`/actuator/prometheus`), indiferent de `TELEMETRY_ENABLED`.

Pe un volum Keycloak care are deja realm-ul `online-shop` (importul e sărit), clientul `online-shop-grafana` se adaugă o singură dată, cu stiva pornită și `GRAFANA_CLIENT_SECRET` în `.env` (scriptul e idempotent și pune secretul din `.env` pe clientul existent):

```bash
cd online-shop-ops
bash keycloak/add-grafana-client.sh
```

## Dezvoltare locală

Memorie: infrastructura completă de mai jos (cu monitorizarea: Prometheus, Grafana, Tempo, Loki, Alloy) cere cel puțin 4 GB RAM liberi pe Linux, fără `api` și `ai` din IDE; pe o mașină de 2 GB (de exemplu o instanță `t3.small`) se blochează. Fără monitorizare, doar strictul necesar (MySQL, pgvector, Keycloak, `oauth2-proxy`, nginx; măsurat în jur de 1 GB):

```bash
cd online-shop-ops
docker compose -f docker-compose.local.yaml up -d --wait mysql pgvector keycloak oauth2-proxy nginx
```

nginx nu așteaptă Grafana (rezolvă numele la rulare), deci pornește fără ea; `/grafana/` răspunde `502` cât timp Grafana nu rulează. Fără monitorizare nu pui `TELEMETRY_ENABLED=true` la `api` și `ai` (implicit e oprit). `host.docker.internal` vine din `extra_hosts` cu `host-gateway`: pe Docker Desktop merge direct, iar pe Linux rezolvă la adresa gateway-ului rețelei Docker (confirmat pe un server Linux: `172.17.0.1`).

`online-shop-ops/docker-compose.local.yaml` pornește doar infrastructura (MySQL, pgvector, Keycloak, nginx, `oauth2-proxy`, Prometheus, Grafana, Tempo, Loki, Alloy), fără `api`, `ai` și clienți; le rulezi din IDE. Adresele rămân cele din stiva completă (`http://localhost/api/…`, `/mcp`, `/realms/…`, `/grafana/`): nginx trimite `/api/` către `host.docker.internal:8080` și `/api/assistant/`, `/mcp` către `host.docker.internal:8081` (prin `upstream`-urile `ide-api` și `ide-ai` din `nginx/templates/local-upstreams.conf.template`, rezolvate la pornire: `host.docker.internal` vine din `extra_hosts`, pe care DNS-ul Docker nu îl vede, deci aici nu merge rezolvarea la rulare; adresa gazdei nu se schimbă când repornești aplicația din IDE), iar Prometheus citește metricile tot de pe gazdă. MySQL (3306) și pgvector (5433) sunt publicate aici, pentru IDE; nginx publică doar portul 80 (clienții nu rulează în acest compose). Pe portul 4318 al gazdei (doar `127.0.0.1`) stă Alloy, unde trimit trace-urile și logurile serviciile din IDE.

```bash
cd online-shop-ops
docker compose -f docker-compose.local.yaml up -d
```

În IDE, `api` (8080) și `ai` (8081) pornesc cu aceste variabile de mediu:

| Serviciu | Variabile |
|---|---|
| `api` | `TELEMETRY_ENABLED=true` (restul au valori implicite potrivite: MySQL pe `localhost:3306`, utilizator și parolă `shop`, emitentul `http://localhost/realms/online-shop`) |
| `ai` | `TELEMETRY_ENABLED=true`, `DB_USERNAME` și `DB_PASSWORD` cu valorile `AI_DB_USERNAME` și `AI_DB_PASSWORD` din `.env`, `ANTHROPIC_API_KEY` dacă vrei asistentul |

Dacă 8080 sau 8081 sunt ocupate, pui portul liber în `.env` (`API_PORT=18080`, `AI_PORT=18081`; nginx și Prometheus îl folosesc) și în IDE (`PORT=18080` la `api`, `PORT=18081` și `SHOP_API_URL=http://localhost:18080` la `ai`).

Cele două fișiere compose au același nume de proiect (`online-shop`) și aceleași volume, deci folosești unul sau celălalt, niciodată amândouă deodată. Trecerea, fără să pierzi date:

```bash
docker compose down
docker compose -f docker-compose.local.yaml up -d

docker compose -f docker-compose.local.yaml down
docker compose up -d
```

`down` fără `-v` șterge doar containerele; bazele de date, Keycloak și datele de monitorizare rămân în volume. Scripturile `keycloak/*.sh` merg în ambele moduri.

## Swagger

Documentația API (`/swagger-ui.html` și `/v3/api-docs`) e accesibilă doar prin Keycloak, doar conturilor cu rolul `ADMIN`:

1. deschizi http://localhost/swagger-ui.html; fără sesiune, nginx te redirectează (302) la `/oauth2/start`, iar `oauth2-proxy` te duce la login-ul Keycloak (realm `online-shop`) și, după autentificare, înapoi la pagina cerută;
2. un cont `CUSTOMER` primește 403 „The API documentation is only for accounts with the ADMIN role” (cu un link către alt cont); un `ADMIN` se creează cu `create-admin.sh`;
3. în Swagger UI, „Authorize” cere un token prin Keycloak (authorization code cu PKCE, clientul public `online-shop-swagger`); cu el încerci rutele protejate, de exemplu `POST /api/products`;
4. ieșirea: http://localhost/oauth2/sign_out (șterge sesiunea și încheie și sesiunea Keycloak). Sesiunea de documentație durează 10 minute, apoi te trimite din nou la Keycloak (cu sesiunea Keycloak activă, fără parolă).

Cum e făcut: nginx cere la fiecare cerere către documentație un verdict de la `oauth2-proxy` (`auth_request`), serviciu legat la Keycloak prin clientul confidențial `online-shop-docs` și care lasă să treacă doar rolul de realm `ADMIN`. Nginx trimite mai departe către `api` tokenul adminului, iar `api` cere permisiunea `API_DOCS_READ` (a rolului `ADMIN`) pe rutele de documentație: nici din rețeaua compose, ocolind nginx, documentația nu răspunde fără token de admin.

Pe un volum Keycloak care are deja realm-ul `online-shop` (importul e sărit), clienții `online-shop-docs` și `online-shop-swagger` se adaugă o singură dată, cu stiva pornită și `DOCS_CLIENT_SECRET` în `.env` (scriptul e idempotent și pune secretul din `.env` pe clientul existent):

```bash
cd online-shop-ops
bash keycloak/add-docs-client.sh
```

`online-shop-docs/openapi.yaml` se reexportă cu tokenul unui admin, direct de la `api`, din containerul lui (`docker compose exec` merge cu orice nume de proiect compose, spre deosebire de un `docker run --network <proiect>_default`):

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=online-shop-cli \
  --data-urlencode "username=<email-admin>" --data-urlencode "password=<parola>" \
  http://localhost/realms/online-shop/protocol/openid-connect/token | jq -r .access_token)
cd online-shop-ops
docker compose exec -T api curl -s -H "Authorization: Bearer $TOKEN" \
  -H 'X-Forwarded-Host: localhost' -H 'X-Forwarded-Proto: http' \
  http://localhost:8080/v3/api-docs.yaml > ../online-shop-docs/openapi.yaml
```

La `api` pornit din IDE (8080), documentația cere același token de admin în `Authorization: Bearer`.

## Testele

```bash
cd online-shop-api && mvn verify
cd online-shop-ai && mvn verify
cd online-shop-client-react && npm ci && npm run lint && npm test && npm run build && npx playwright test
```

Testele de integrare (`*IT`) pornesc MySQL, pgvector și Keycloak (cu realm-ul de test din `src/test/resources/keycloak/`) în Docker, prin Testcontainers; tokenurile sunt reale, luate de la Keycloak. Playwright pornește clientul pe un port de test propriu (React 5178), cu API-ul mock-uit.

## Testele cap-coadă (`online-shop-e2e`)

Suita `online-shop-e2e/` (Playwright + TypeScript, proiect Node separat) rulează pe stiva reală, cu Keycloak real, nu cu autentificarea de test și nu cu API mock-uit: stiva locală de pe `http://localhost` sau un server cu HTTPS. Ținta se dă prin variabile de mediu (sau într-un `.env` local, din `.env.example`, ignorat de git):

| Variabilă | Implicit | Ce e |
|---|---|---|
| `SHOP_URL` | `http://localhost` | backend, Keycloak, Swagger, Grafana, MCP |
| `REACT_URL` | `http://localhost:5173` | clientul React |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD` | fără (obligatorii) | un cont `ADMIN` din realm (`create-admin.sh`) |
| `ASSISTANT` | `off` | `off`: UI-ul arată un mesaj lizibil (răspunsul 503 e simulat în browser, fără apel plătit); `real`: o întrebare pe client, apel plătit |
| `WORKERS`, `INSECURE_TLS` | `2`, – | procese paralele; `INSECURE_TLS=1` pentru certificate de probă (`CERTBOT_STAGING=1`) |

Proiectele Playwright: `react` (20 de teste de client: catalog, cont nou, login, reload, logout, eșec la schimbul codului, coș și comandă, 409, `/forbidden`, CRUD de admin, asistent), `ui` (Swagger, Grafana cu Loki și Tempo, cookie-uri) și `api` (fără browser: MCP, reguli de acces, expunere). Fiecare client de test are contul lui (`e2e-<timestamp>-…@example.com`, înregistrat prin pagina Keycloak), produsele sunt `e2e-…` și se șterg la final; testele doar-https se sar pe `http://localhost`, cu motivul afișat la sfârșitul rulării. Fiecare test de browser pică la orice eroare de consolă, cerere eșuată, cerere către alt port sau origine și conținut mixt.

```bash
cd online-shop-e2e && npm ci
export ADMIN_EMAIL=<email-admin> ADMIN_PASSWORD=<parola-admin>
npm test                # toate proiectele
npm run test:clients    # react
npm run test:api        # fără browser
npm run report          # raportul HTML (reports/html; REPORTS_DIR=<folder> pentru rulări în paralel)
```

Pe serverul public (cele două hosturi sslip.io, înregistrarea de conturi trebuie să fie deschisă în realm; `ASSISTANT=off` nu costă nimic):

```bash
cd online-shop-e2e
IP=13-63-154-151
SHOP_URL=https://shop.$IP.sslip.io REACT_URL=https://react.$IP.sslip.io \
ADMIN_EMAIL=<email-admin> ADMIN_PASSWORD=<parola-admin> ASSISTANT=off npm test
```

Pe stiva locală, într-un proiect compose separat de cel de lucru: `cp -R online-shop-ops /tmp/ops-e2e && cd /tmp/ops-e2e && rm -f .env && bash init-env.sh`, apoi `docker compose -p online-shop-e2e up -d --wait` și `COMPOSE_PROJECT_NAME=online-shop-e2e bash create-admin.sh <email> <parola> "<nume>"` (fără variabilă, scriptul ar lucra pe proiectul `online-shop`); la final `docker compose --profile tools -p online-shop-e2e down -v`. Conturile `e2e-…` rămân în Keycloak (nu există ștergere fără contul master); traseele și rapoartele (`reports/`, ignorate de git) pot conține parola adminului tastată în formularul Keycloak, deci nu se partajează.

## Schema bazelor de date

MySQL: doar prin migrările Flyway din `online-shop-api/src/main/resources/db/migration/` (Hibernate doar validează). Excepție: tabelul de vectori din pgvector îl creează Spring AI la pornire (`initialize-schema: true`), fiindcă forma lui ține de biblioteca de vector store, nu de domeniul magazinului.

Migrarea `V6__move_accounts_to_keycloak.sql` mută conturile în Keycloak și atinge datele vechi astfel: coșurile existente se șterg (coșul se leagă acum de `sub`-ul din Keycloak); comenzile vechi rămân, cu `customer_id = legacy-<id vechi>` și cu emailul și numele din tabelul `users`; tabelul `users` dispare, iar conturile și parolele vechi nu se mută automat în Keycloak. Un client care se înregistrează acum în Keycloak primește alt `sub`, deci comenzile lui vechi nu mai apar la el (`GET /api/orders` filtrează după `sub`); adminul le vede în continuare prin `GET /api/admin/orders`.

## Serverul MCP: permisiuni

`/mcp` e protejat de Keycloak: primește doar tokenuri cu scope-ul `mcp` (audiența `online-shop-mcp`), iar fiecare unealtă cere un rol de client al `online-shop-mcp`:

| Unealtă | Permisiune | Implicit |
|---|---|---|
| `search_products` | `products.search` | `CUSTOMER`, `ADMIN` |
| `get_product` | `products.read` | `CUSTOMER`, `ADMIN` |
| `list_categories` | `categories.list` | `CUSTOMER`, `ADMIN` |
| `list_my_orders` | `orders.read-own` | `CUSTOMER`, `ADMIN` |
| `get_order` | `orders.read` | `ADMIN` |

`get_order` citește orice comandă, prin `GET /api/admin/orders/{id}` (permisiunea `ORDER_READ_ALL`, doar `ADMIN`); `list_my_orders` rămâne pe comenzile proprii. Argumentele necunoscute sunt refuzate (rezultat cu `isError: true`, care numește argumentul), nu ignorate: `search_products {"query":"monitor"}` nu întoarce tot catalogul, parametrul corect e `search`.

Permisiunile se dau și se iau din consola Keycloak (Realm roles → `CUSTOMER` → Associated roles, sau Users → Role mapping, filtrat pe clientul `online-shop-mcp`), fără schimbare de cod; `tools/list` arată doar uneltele permise. Detalii, comportamentul la erori și descoperirea (`/.well-known/oauth-protected-resource`): `online-shop-docs/api-contract.md`, „MCP: autorizare”.

Pe un volum Keycloak care are deja realm-ul `online-shop` (importul e sărit), schimbările se aplică cu stiva pornită; scriptul se poate rula de câte ori vrei (a doua rulare nu schimbă nimic, la fel `add-docs-client.sh` și `add-grafana-client.sh`):

```bash
cd online-shop-ops
bash keycloak/add-mcp-permissions.sh
```

## Serverul MCP în Claude Code

`.mcp.json` din rădăcină înregistrează serverul `online-shop`, cu clientul OAuth `online-shop-mcp-client` și portul fix 8765 pentru întoarcerea din browser. Din `claude`: `/mcp`, apoi autentificarea serverului `online-shop` (se deschide pagina de login Keycloak). Fără browser, cu un token luat de mână:

```bash
export SHOP_TOKEN=$(curl -s -d grant_type=password -d client_id=online-shop-cli -d scope=mcp \
  --data-urlencode "username=<email>" --data-urlencode "password=<parola>" \
  http://localhost/realms/online-shop/protocol/openid-connect/token | jq -r .access_token)
claude mcp add --transport http --header "Authorization: Bearer $SHOP_TOKEN" online-shop-token http://localhost/mcp
```

Tokenul trebuie luat cu `scope=mcp` (ca mai sus și în `probe-mcp.sh`): un token fără acest scope e valid pe `/api/*` (`/api/users/me` → `200`), dar `/mcp` îl refuză cu `401`, deci un `401` doar pe `/mcp` înseamnă de obicei scope-ul lipsă, nu un token expirat. Tokenul expiră (15 minute): îl iei din nou când primești 401. Proba fără Claude: `SHOP_EMAIL=<email> SHOP_PASSWORD=<parola> bash online-shop-ops/probe-mcp.sh` (afișează uneltele permise utilizatorului).

## Imaginile

Compose-ul doar trage imaginile. Construirea și publicarea (amd64 + arm64) se fac din CI, la fiecare tag `v*` (jobul `images` construiește fiecare imagine direct din Dockerfile-ul ei), sau de mână, din rădăcina repo-ului, cu versiunea din `docker-compose.yaml`:

```bash
docker buildx build --platform linux/amd64,linux/arm64 --push \
  -t bogdandanielioan/agentic-online-shop-api:2.1.0 online-shop-api
docker buildx build --platform linux/amd64,linux/arm64 --push \
  -t bogdandanielioan/agentic-online-shop-ai:2.1.0 -f online-shop-ai/Dockerfile .
docker buildx build --platform linux/amd64,linux/arm64 --push \
  -t bogdandanielioan/agentic-online-shop-client:2.1.0 online-shop-client-react
```

Versiunea imaginilor e tagul din `docker-compose.yaml`; la o versiune nouă se schimbă acolo, apoi se pune tagul git. Imaginea clientului citește adresele API-ului, ale serviciului AI și ale Keycloak la pornire, din `/config.json`; nu există variabile de build. Pe server se montează un `config.json` propriu peste `/usr/share/nginx/html/config.json` (`docker-compose.server.yaml` o face, vezi „Pe un server cu HTTPS”).

Actualizarea unei stive pornite, după o versiune nouă: `docker compose pull && docker compose up -d --wait` recreează doar serviciile cu imagine nouă; nu mai e nevoie de `nginx -s reload`, fiindcă nginx rezolvă numele serviciilor la rulare (vezi „Pornire”). Excepție: dacă s-au schimbat șabloanele din `online-shop-ops/nginx/templates/` (fișiere montate în container, pe care compose nu le urmărește), nginx se recreează o dată: `docker compose up -d --force-recreate nginx`.

Pentru o rulare locală din sursă construiești imaginile pentru platforma ta, din rădăcina repo-ului, cu aceleași taguri, și compose-ul le folosește în loc să le tragă (`pull_policy: missing`, implicit); `up` îl rulezi din `online-shop-ops`:

```bash
docker build -t bogdandanielioan/agentic-online-shop-api:2.1.0 online-shop-api
docker build -t bogdandanielioan/agentic-online-shop-ai:2.1.0 -f online-shop-ai/Dockerfile .
docker build -t bogdandanielioan/agentic-online-shop-client:2.1.0 online-shop-client-react
cd online-shop-ops && docker compose up -d
```

Harta features-urilor, cu commit-urile fiecăruia: `online-shop-docs/FEATURES.md`.
