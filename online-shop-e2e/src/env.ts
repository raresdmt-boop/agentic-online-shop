import { existsSync } from 'node:fs'

if (existsSync('.env')) {
  process.loadEnvFile('.env')
}

function origin(value: string): string {
  return value.replace(/\/+$/, '')
}

export type AssistantMode = 'real' | 'off'

export interface Env {
  shop: string
  react: string
  assistant: AssistantMode
  https: boolean
  insecureTls: boolean
  runId: string
}

const assistant = process.env['ASSISTANT'] ?? 'off'
if (assistant !== 'real' && assistant !== 'off') {
  throw new Error(`ASSISTANT must be "real" or "off", got "${assistant}"`)
}

process.env['E2E_RUN_ID'] ??= String(Date.now())

const shop = origin(process.env['SHOP_URL'] ?? 'http://localhost')

export const env: Env = {
  shop,
  react: origin(process.env['REACT_URL'] ?? 'http://localhost:5173'),
  assistant,
  https: shop.startsWith('https://'),
  insecureTls: process.env['INSECURE_TLS'] === '1',
  runId: process.env['E2E_RUN_ID'],
}

if (env.insecureTls) {
  process.env['NODE_TLS_REJECT_UNAUTHORIZED'] = '0'
}

export function requiredCredentials(): { email: string; password: string } {
  const email = process.env['ADMIN_EMAIL']
  const password = process.env['ADMIN_PASSWORD']
  if (!email || !password) {
    throw new Error('ADMIN_EMAIL and ADMIN_PASSWORD are required (see .env.example)')
  }
  return { email, password }
}

export const realm = 'online-shop'
export const keycloakBase = `${env.shop}/realms/${realm}`
export const tokenUrl = `${keycloakBase}/protocol/openid-connect/token`
