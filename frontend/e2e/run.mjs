import { spawn } from 'node:child_process'
import path from 'node:path'

/**
 * 启动 API 替身和 Vite，再运行真实 Chromium 回归，最后清理子进程。
 * 需要本机安装 Google Chrome（Playwright 以 channel=chrome 启动）。
 */

const frontendDir = path.resolve(import.meta.dirname, '..')
const mockPort = process.env.E2E_MOCK_PORT || '8081'
const appPort = process.env.E2E_APP_PORT || '5173'
const artifactDir = process.env.E2E_ARTIFACT_DIR || path.join(frontendDir, 'e2e', '.artifacts')

const children = []
const spawnChild = (command, args, options = {}) => {
  const child = spawn(command, args, {
    cwd: frontendDir,
    stdio: 'inherit',
    env: { ...process.env, ...options.env }
  })
  children.push(child)
  return child
}

const waitFor = async (url, timeoutMs = 30000) => {
  const started = Date.now()
  while (Date.now() - started < timeoutMs) {
    try {
      const response = await fetch(url)
      if (response.ok) return
    } catch {
      // Server not ready yet.
    }
    await new Promise(resolve => setTimeout(resolve, 250))
  }
  throw new Error(`Timed out waiting for ${url}`)
}

const main = async () => {
  const mock = spawnChild(process.execPath, ['e2e/mock-api.mjs'], {
    env: { E2E_MOCK_PORT: mockPort, E2E_ARTIFACT_DIR: artifactDir }
  })
  const vite = spawnChild(process.execPath, ['node_modules/vite/bin/vite.js', '--host', '127.0.0.1', '--port', appPort, '--strictPort'], {
    env: { VITE_API_TARGET: `http://127.0.0.1:${mockPort}` }
  })

  let childFailure = null
  mock.on('exit', code => { if (code !== 0 && childFailure === null) childFailure = `mock api exited with ${code}` })
  vite.on('exit', code => { if (code !== 0 && childFailure === null) childFailure = `vite exited with ${code}` })

  await waitFor(`http://127.0.0.1:${mockPort}/__health`)
  await waitFor(`http://127.0.0.1:${appPort}/`)
  if (childFailure) throw new Error(childFailure)

  const smoke = spawnChild(process.execPath, ['e2e/browser-smoke.mjs'], {
    env: {
      E2E_BASE_URL: `http://127.0.0.1:${appPort}`,
      E2E_MOCK_URL: `http://127.0.0.1:${mockPort}`,
      E2E_ARTIFACT_DIR: artifactDir
    }
  })
  const exitCode = await new Promise(resolve => smoke.on('exit', resolve))
  if (exitCode !== 0) throw new Error(`browser smoke failed with ${exitCode}`)
}

try {
  await main()
  console.log('E2E PASS')
} catch (error) {
  console.error(error instanceof Error ? error.message : error)
  process.exitCode = 1
} finally {
  for (const child of children) {
    if (!child.killed) child.kill('SIGTERM')
  }
}
