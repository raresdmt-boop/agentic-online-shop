# online-shop — contractul API

Contractul dintre `online-shop-api`, `online-shop-ai` și clientul (`online-shop-client-react` 5173), cu adresele citite la pornire din `/config.json`. Backend-ul (API, AI, Keycloak) are o singură intrare, nginx pe `http://localhost` (portul 80); căile rămân cele de mai jos, nginx nu taie prefixe. JSON peste tot, erori ca `ProblemDetail`. Pe un server cu HTTPS aceleași căi merg pe `https://shop.<ip-cu-liniuțe>.sslip.io`, iar clientul pe `react.` (README, „Pe un server cu HTTPS”).

## Erori

```json
{"status": 409, "title": "Conflict", "detail": "Product with name 'X' already exists"}
```

La 400 de validare apare și `errors`: `{"name": "must not be blank"}`.

| Cod | Când |
|---|---|
| 400 | corp invalid |
| 401 | fără token sau token invalid (și pe rutele publice, dacă trimiți un token invalid sau expirat) |
| 403 | token valid, fără permisiunea cerută |
| 404 | resursa nu există (sau nu e a ta) |
| 409 | regulă de business încălcată |
| 500 | eroare neașteptată: `ProblemDetail` cu `detail` fix `Unexpected server error`, fără mesajul excepției; cauza se vede în logul serviciului (nivel ERROR, cu `trace_id` și `span_id`, deci din log se sare în trace) |

## Autentificare

Conturile stau în Keycloak (realm `online-shop`, `http://localhost/realms/online-shop`). API-ul nu are rute de login sau de înregistrare și nu ține parole: doar verifică tokenul din `Authorization: Bearer <token>`.

| Cine | Cum apare contul | Rol |
|---|---|---|
| client | se înregistrează singur, pe pagina de înregistrare a Keycloak | `CUSTOMER`, dat automat |
| administrator | îl creează cine administrează Keycloak, din consolă sau cu `online-shop-ops/create-admin.sh` | `ADMIN` |

| Rută | Acces | Corp | Răspuns |
|---|---|---|---|
| `GET /api/users/me` | autentificat | — | 200 `UserResponse` |

```
UserResponse  {id, email, fullName, roles: [string], authorities: [string]}
```

`id` este id-ul contului din Keycloak (`sub`).

Tokenul: RS256, emis de `http://localhost/realms/online-shop`. API-ul verifică semnătura și `iss`. Folosește `sub`, `email`, `name` și `realm_access.roles`; permisiunile se deduc din rol, în cod. `online-shop-ai` validează același token, față de același emitent.

Clienții din realm: `online-shop-client` (public, PKCE, pentru clientul React), `online-shop-cli` (public, cu parolă directă, pentru curl, Postman și teste), `online-shop-mcp-client` (public, PKCE, pentru aplicațiile MCP; redirect pe loopback `http://localhost/*` și `http://127.0.0.1/*`, orice port), `online-shop-mcp` (resursa serverului MCP, fără login propriu; poartă rolurile uneltelor), `online-shop-docs` (confidențial, pentru `oauth2-proxy` din fața documentației; redirect `http://localhost/oauth2/callback`) și `online-shop-swagger` (public, PKCE, pentru butonul „Authorize” din Swagger UI; redirect `http://localhost/swagger-ui/oauth2-redirect.html`):

```bash
curl -s -d grant_type=password -d client_id=online-shop-cli \
  -d username=<email> -d password=<parola> \
  http://localhost/realms/online-shop/protocol/openid-connect/token | jq -r .access_token
```

| Rol | Permisiuni |
|---|---|
| `CUSTOMER` | `CART_MANAGE`, `ORDER_CREATE`, `ORDER_READ_OWN` |
| `ADMIN` | toate cele de mai sus + `PRODUCT_WRITE`, `CATEGORY_WRITE`, `ORDER_READ_ALL`, `ORDER_MANAGE`, `API_DOCS_READ` |

## Documentația API (Swagger)

| Rută | Acces | Răspuns |
|---|---|---|
| `GET /swagger-ui.html`, `/swagger-ui/**` | `API_DOCS_READ` (rolul `ADMIN`) | Swagger UI |
| `GET /v3/api-docs`, `/v3/api-docs.yaml`, `/v3/api-docs/**` | `API_DOCS_READ` (rolul `ADMIN`) | documentul OpenAPI (JSON / YAML) |

Prin nginx, accesul trece prin Keycloak: la fiecare cerere către aceste căi nginx cere un verdict de la `oauth2-proxy` (`auth_request`, clientul confidențial `online-shop-docs`, doar rolul de realm `ADMIN`):

| Situație | Răspuns |
|---|---|
| fără sesiune | 302 la `/oauth2/start?rd=<calea cerută>`, apoi la login-ul Keycloak; după autentificare, înapoi la calea cerută; specificația nu apare în răspuns |
| sesiune de `CUSTOMER` (fără rolul `ADMIN`) | 403, pagină cu textul „The API documentation is only for accounts with the ADMIN role” și link către alt cont |
| sesiune de `ADMIN` | 200 |

`oauth2-proxy` ține sesiunea într-un cookie (`_oauth2_proxy`, 10 minute, mai puțin decât cele 15 ale tokenului); `/oauth2/sign_out` o șterge și încheie și sesiunea Keycloak. Nginx pune pe cererea către `api` tokenul adminului din sesiune (`Authorization: Bearer`), iar `api` verifică `API_DOCS_READ`: fără token 401, cu token de `CUSTOMER` 403, cu token de `ADMIN` 200 (și direct, în rețeaua compose). `/actuator/health/**` rămâne public.

Documentul descrie schema de securitate `keycloak` (OAuth2, authorization code cu PKCE, `authorizationUrl` și `tokenUrl` din emitentul `KEYCLOAK_ISSUER_URI`, scope `openid`); Swagger UI folosește clientul `online-shop-swagger`, cu întoarcerea la `http://localhost/swagger-ui/oauth2-redirect.html`. Pe un volum Keycloak existent: `bash online-shop-ops/keycloak/add-docs-client.sh` (idempotent).

## Actuator

| Rută | Acces | Răspuns |
|---|---|---|
| `GET /actuator/health/**` | public | starea serviciului |
| `GET /actuator/prometheus` | public în rețeaua compose | metricile în formatul Prometheus |

Nginx nu rutează `/actuator/` și, în general, nicio cale care nu e în contract: doar `/` răspunde 200 (lista căilor), restul 404; prin `http://localhost/actuator/…` răspunsul e 404, deci metricile se văd doar din rețeaua compose (Prometheus) sau de pe portul serviciului pornit din IDE. Serviciul `ai` are aceleași două rute (restul căilor din afara `/api/assistant/` și `/mcp` rămân interzise).

## Categorii

| Rută | Acces | Corp | Răspuns |
|---|---|---|---|
| `GET /api/categories` | public | — | 200 `[CategoryResponse]`, sortate după nume |
| `GET /api/categories/{id}` | public | — | 200 / 404 |
| `POST /api/categories` | `CATEGORY_WRITE` | `{name}` | 201 + `Location` / 409 nume duplicat |
| `PUT /api/categories/{id}` | `CATEGORY_WRITE` | `{name}` | 200 / 404 / 409 |
| `DELETE /api/categories/{id}` | `CATEGORY_WRITE` | — | 204 / 404 / 409 dacă are produse |

```
CategoryResponse  {id, name}
```

## Produse

| Rută | Acces | Corp | Răspuns |
|---|---|---|---|
| `GET /api/products` | public | — | 200 `PageResponse<ProductResponse>` |
| `GET /api/products/{id}` | public | — | 200 / 404 |
| `POST /api/products` | `PRODUCT_WRITE` | `ProductRequest` | 201 + `Location` / 409 / 404 categorie |
| `PUT /api/products/{id}` | `PRODUCT_WRITE` | `ProductRequest` | 200 / 404 / 409 |
| `DELETE /api/products/{id}` | `PRODUCT_WRITE` | — | 204 / 404 |

Parametri la listă: `categoryId`, `search` (în nume, fără diferență de majuscule), `page` (implicit 0), `size` (implicit 12, maximum 50), `sort` (`name`, `price`, `createdAt`; implicit `name`), `direction` (`asc` / `desc`; implicit `asc`).

```
ProductRequest   {name, description, price, stock, categoryId}
ProductResponse  {id, name, description, price, stock, createdAt, category: CategoryResponse}
PageResponse<T>  {content: [T], page, size, totalElements, totalPages}
```

## Coș

Toate rutele cer `CART_MANAGE`; coșul e al contului din token (`sub`).

| Rută | Corp | Răspuns |
|---|---|---|
| `GET /api/cart` | — | 200 `CartResponse` (gol dacă nu există) |
| `POST /api/cart/items` | `{productId, quantity}` | 200 `CartResponse`; adună cantitatea dacă produsul e deja în coș / 404 produs |
| `PUT /api/cart/items/{productId}` | `{quantity}` | 200 `CartResponse` / 404 dacă produsul nu e în coș |
| `DELETE /api/cart/items/{productId}` | — | 204 / 404 |

```
CartResponse      {items: [CartItemResponse], total}
CartItemResponse  {productId, name, unitPrice, quantity, lineTotal}
```

`quantity` ≥ 1.

## Comenzi

| Rută | Acces | Corp | Răspuns |
|---|---|---|---|
| `POST /api/orders` | `ORDER_CREATE` | — | 201 + `Location` `OrderResponse` / 409 coș gol / 409 stoc insuficient |
| `GET /api/orders` | `ORDER_READ_OWN` | — | 200 `[OrderResponse]`, cele mai noi primele |
| `GET /api/orders/{id}` | `ORDER_READ_OWN` | — | 200 / 404 dacă nu e a ta |
| `GET /api/admin/orders` | `ORDER_READ_ALL` | — | 200 `PageResponse<OrderResponse>` (`page`, `size`, `status`) |
| `GET /api/admin/orders/{id}` | `ORDER_READ_ALL` | — | 200 `OrderResponse` al oricărui client / 404 dacă nu există |
| `PATCH /api/admin/orders/{id}/status` | `ORDER_MANAGE` | `{status}` | 200 / 404 / 409 tranziție nepermisă |

```
OrderResponse      {id, status, total, createdAt, customerEmail, items: [OrderItemResponse]}
OrderItemResponse  {productId, productName, unitPrice, quantity, lineTotal}
```

`productId` e `null` dacă produsul a fost șters între timp; numele și prețul rămân cele de la plasare.

Plasarea comenzii, într-o singură tranzacție: scade stocul, copiază prețul și numele în `order_items`, golește coșul.

Stări: `NEW → PAID → SHIPPED`; `NEW → CANCELLED` și `PAID → CANCELLED` readuc stocul. Orice altă tranziție → 409.

## Asistent (`online-shop-ai`)

| Rută | Acces | Corp | Răspuns |
|---|---|---|---|
| `POST /api/assistant/ask` | autentificat (același token) | `{question}` | 200 `{answer, sources: [{title, excerpt}]}` |
| `POST /api/assistant/index` | rolul `ADMIN` | — | 200 `{documents, chunks}` |

Serverul MCP: `POST /mcp` (Streamable HTTP), protejat de Keycloak; vezi „MCP: autorizare”.

## MCP: autorizare

`/mcp` primește doar tokenuri din realm cu audiența `online-shop-mcp`, adică cerute cu scope-ul `mcp` (clienții `online-shop-cli` și `online-shop-mcp-client` îl pot cere; un token obișnuit al magazinului are `aud: account` și e refuzat cu 401). Fiecare unealtă cere o permisiune proprie, care este un rol de client al `online-shop-mcp`; rolurile apar în token la `resource_access.online-shop-mcp.roles`, iar `online-shop-ai` le transformă în autorități `MCP_<rol>`.

| Unealtă | Permisiune (rol de client) | Autoritate | Implicit |
|---|---|---|---|
| `search_products` | `products.search` | `MCP_products.search` | `CUSTOMER`, `ADMIN` |
| `get_product` | `products.read` | `MCP_products.read` | `CUSTOMER`, `ADMIN` |
| `list_categories` | `categories.list` | `MCP_categories.list` | `CUSTOMER`, `ADMIN` |
| `list_my_orders` | `orders.read-own` | `MCP_orders.read-own` | `CUSTOMER`, `ADMIN` |
| `get_order` | `orders.read` | `MCP_orders.read` | doar `ADMIN`; citește orice comandă prin `GET /api/admin/orders/{id}` |

`CUSTOMER` și `ADMIN` sunt roluri compuse peste aceste roluri de client. În consola Keycloak (`http://localhost/admin/`, realm `online-shop`):

- unealtă dată sau luată unui rol: Realm roles → `CUSTOMER` → Associated roles → Assign role → Filter by clients → `online-shop-mcp`; sau Unassign pentru a o lua;
- unealtă dată unui singur utilizator: Users → utilizatorul → Role mapping → Assign role → Filter by clients → `online-shop-mcp`;
- din linia de comandă: `kcadm.sh add-roles -r online-shop --rname CUSTOMER --cclientid online-shop-mcp --rolename orders.read` (`remove-roles` pentru a o lua).

Schimbarea se vede la tokenul următor (cel curent mai ține până expiră, 15 minute); nu se schimbă cod.

Comportament:

- fără token, sau cu token fără audiența `online-shop-mcp`: 401 cu `WWW-Authenticate: Bearer resource_metadata="http://localhost/.well-known/oauth-protected-resource/mcp"` (la token invalid, în plus `error="invalid_token"`);
- `tools/list` arată doar uneltele permise apelantului;
- unealtă chemată fără permisiune (inclusiv una ascunsă din listă): rezultat MCP cu `isError: true` și textul `Access denied: missing permission <rol>`, urmat pe a doua linie de `Ask an administrator to grant this permission in Keycloak`;
- erorile de protocol (sesiune lipsă 400, sesiune necunoscută 404) sunt obiecte JSON-RPC `{code, message}`, fără stack trace;
- argumentele necunoscute sunt refuzate, nu ignorate: `search_products {"query":"monitor"}` întoarce rezultat cu `isError: true` și un mesaj care numește argumentul (parametrul corect e `search`);
- uneltele de comenzi trimit mai departe tokenul apelantului către `api`, care aplică regulile lui: `list_my_orders` merge pe `GET /api/orders` (un client își vede doar comenzile lui), `get_order` pe `GET /api/admin/orders/{id}` (doar `ADMIN`, orice comandă); tokenul cu scope-ul `mcp` e acceptat și de `api`.

Descoperire (RFC 9728 și RFC 8414), prin nginx:

| Rută | Răspuns |
|---|---|
| `GET /.well-known/oauth-protected-resource` și `/.well-known/oauth-protected-resource/mcp` | 200 `{resource: "http://localhost/mcp", authorization_servers: ["http://localhost/realms/online-shop"], scopes_supported: ["mcp"], bearer_methods_supported: ["header"], …}`, public |
| `GET /.well-known/oauth-authorization-server/realms/online-shop` | metadata Keycloak (către Keycloak) |
| `GET /realms/online-shop/.well-known/openid-configuration` | metadata OIDC (către Keycloak) |

`resource` vine din `MCP_RESOURCE_URI` (implicit `http://localhost/mcp`); pe un server cu HTTPS îl pune `docker-compose.server.yaml` (`https://shop.<ip-cu-liniuțe>.sslip.io/mcp`), împreună cu `KC_HOSTNAME` și `KEYCLOAK_ISSUER_URI` (README, „Pe un server cu HTTPS”). Înregistrarea dinamică de clienți (RFC 7591) nu e activată: politica „Trusted Hosts” a Keycloak o refuză (403); aplicațiile MCP folosesc clientul `online-shop-mcp-client`.

Pe un volum Keycloak existent, realm-ul nu se reimportă: `bash online-shop-ops/keycloak/add-mcp-permissions.sh` aplică aceleași schimbări prin `kcadm` (idempotent).
