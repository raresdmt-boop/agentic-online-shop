import { request } from '@playwright/test'
import { test, expect } from '../../src/fixtures.ts'
import { env } from '../../src/env.ts'
import { http } from '../../src/http.ts'

const HTTPS_ONLY = 'ținta e http (SHOP_URL=http://localhost): antetele nginx, redirectul 301 și ascunderea consolei Keycloak există doar pe 443'

const NOT_ROUTED = ['/actuator', '/actuator/health', '/actuator/prometheus', '/actuator/env', '/metrics', '/V3/api-docs', '/nu-exista']

for (const path of NOT_ROUTED) {
  test(`${path} pe SHOP_URL -> 404`, async () => {
    const response = await http('GET', `${env.shop}${path}`)

    expect(response.status).toBe(404)
    expect(response.text).not.toMatch(/stackTrace|Whitelabel|\.java:\d+/)
  })
}

test('„/” listează căile și nu dă 404', async () => {
  const response = await http('GET', `${env.shop}/`)

  expect(response.status).toBe(200)
  expect(response.text).toContain('/api/')
})

test('serviciul AI nu publică actuator pe /api/assistant/', async () => {
  const response = await http('GET', `${env.shop}/api/assistant/actuator/health`)

  expect([401, 403, 404]).toContain(response.status)
})

const HEADERS = ['strict-transport-security', 'x-frame-options', 'x-content-type-options', 'referrer-policy']

function hosts(): { label: string; url: string }[] {
  return [
    { label: 'shop', url: env.shop },
    { label: 'react', url: env.react },
  ]
}

test('http -> 301 spre https pe toate hosturile', async () => {
  test.skip(!env.https, HTTPS_ONLY)
  const context = await request.newContext({ ignoreHTTPSErrors: env.insecureTls, maxRedirects: 0 })
  try {
    for (const host of hosts()) {
      const response = await context.get(`${host.url.replace('https://', 'http://')}/api/products`)

      expect(response.status(), host.label).toBe(301)
      expect(response.headers()['location'], host.label).toBe(`${host.url}/api/products`)
    }
  } finally {
    await context.dispose()
  }
})

test('/admin/ și /realms/master dau 404 pe SHOP_URL', async () => {
  test.skip(!env.https, HTTPS_ONLY)

  for (const path of ['/admin/', '/admin', '/admin/master/console/', '/realms/master', '/realms/master/protocol/openid-connect/token']) {
    expect((await http('GET', `${env.shop}${path}`)).status, path).toBe(404)
  }
})

test('antetele de securitate apar o singură dată pe shop și pe client', async () => {
  test.skip(!env.https, HTTPS_ONLY)
  const context = await request.newContext({ ignoreHTTPSErrors: env.insecureTls, maxRedirects: 0 })
  try {
    for (const host of hosts()) {
      for (const path of ['/', '/api/products', '/nu-exista']) {
        const response = await context.get(`${host.url}${path}`)
        const names = response.headersArray().map((header) => header.name.toLowerCase())

        for (const name of HEADERS) {
          const count = names.filter((entry) => entry === name).length
          expect(count, `${name} on ${host.url}${path}`).toBe(1)
        }
      }
    }
  } finally {
    await context.dispose()
  }
})

test('valorile antetelor de securitate pe client', async () => {
  test.skip(!env.https, HTTPS_ONLY)
  const context = await request.newContext({ ignoreHTTPSErrors: env.insecureTls, maxRedirects: 0 })
  try {
    for (const host of hosts().filter((entry) => entry.label !== 'shop')) {
      const headers = (await context.get(`${host.url}/`)).headers()

      expect(headers['strict-transport-security'], host.label).toContain('max-age=31536000')
      expect(headers['x-content-type-options'], host.label).toBe('nosniff')
      expect(headers['x-frame-options'], host.label).toBe('SAMEORIGIN')
      expect(headers['referrer-policy'], host.label).toBe('strict-origin-when-cross-origin')
    }
  } finally {
    await context.dispose()
  }
})
