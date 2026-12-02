import { env, keycloakBase, requiredCredentials } from './env.ts'
import { passwordGrant } from './http.ts'

export default async function globalSetup(): Promise<void> {
  const { email, password } = requiredCredentials()
  const discovery = await fetch(`${keycloakBase}/.well-known/openid-configuration`, {
    signal: AbortSignal.timeout(20_000),
  }).catch((error: unknown) => {
    throw new Error(`SHOP_URL ${env.shop} is not reachable: ${String(error)}`)
  })
  if (!discovery.ok) {
    throw new Error(`Keycloak discovery at ${keycloakBase} answered ${discovery.status}: is the stack up and SHOP_URL right?`)
  }
  try {
    await passwordGrant(email, password, 'mcp')
  } catch (error) {
    throw new Error(`ADMIN_EMAIL / ADMIN_PASSWORD were refused by Keycloak: ${String(error)}`)
  }
  console.log(
    `target: ${env.shop} (react ${env.react}), assistant=${env.assistant}, run ${env.runId}`,
  )
}
