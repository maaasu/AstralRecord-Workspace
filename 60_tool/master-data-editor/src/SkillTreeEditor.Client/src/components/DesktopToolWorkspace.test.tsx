import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { ApiError } from '../api/editorApi'
import { toolJobApi, type MaintenanceDistributionOptions, type ToolCapabilities, type ToolLogLine, type ToolPlan, type ToolRun } from '../api/toolJobApi'
import { DesktopToolRunHistoryProvider, DesktopToolWorkspace } from './DesktopToolWorkspace'

const capabilities: ToolCapabilities = {
  enabled: true, reason: null, workspaceRoot: 'C:/AstralRecord', activeRunId: null,
}
const props = { visible: true, capabilities, onRetryCapabilities: vi.fn(), hasUnsavedSource: false, onOpenHistory: vi.fn() }
const plan: ToolPlan = {
  id: 'plan', toolId: '12', workspaceRoot: capabilities.workspaceRoot,
  configurationPath: null, filebaseSource: null, workspaceMismatch: false, canRun: true,
  warnings: [], summary: ['Lobby の JAR をビルド'], paths: [],
  confirmations: [{ id: 'artifacts', label: '出力先を確認しました' }],
  expiresAtUtc: '',
}
const availablePlan = (fields?: Partial<ToolPlan>): ToolPlan => ({ ...plan, ...fields, expiresAtUtc: new Date(Date.now() + 60000).toISOString() })
const maintenanceCatalog: MaintenanceDistributionOptions = {
  configurationDigest: 'A'.repeat(64),
  options: [
    { id: 'runtime-server-jar', kind: 'Runtime', label: 'Minestom サーバー本体 (server.jar)', source: 'dev/server.jar', destination: 'prod/server.jar' },
    { id: 'runtime-lang', kind: 'Runtime', label: '多言語辞書 (config/lang)', source: 'dev/config/lang', destination: 'prod/config/lang' },
    { id: 'scripts-dist', kind: 'Scripts', label: 'TypeScript スキルバンドル (scripts/dist)', source: 'dev/scripts/dist', destination: 'prod/scripts/dist' },
    { id: 'data-text-displays', kind: 'Data', label: 'テキストディスプレイ (data/text_displays.yml)', source: 'dev/data/text_displays.yml', destination: 'prod/data/text_displays.yml' },
    { id: 'world-hub-skill-tree', kind: 'World', label: 'ワールド: hub/skill_tree', source: 'dev/worlds/hub/skill_tree', destination: 'prod/worlds/hub/skill_tree' },
    { id: 'sync-world-placements', kind: 'PlacementSync', label: 'ワールド配置 DB 同期', source: 'WorldPlacementDevDB', destination: 'WorldPlacementDB' },
  ],
  savedSelection: ['runtime-server-jar', 'world-hub-skill-tree'],
  defaultSeedMasterData: true,
  savedSeedMasterData: 'Config',
  savedWorkflowMode: 'DeployOnly',
}

const candidate = { kind: 'Api' as const, releaseId: 'a'.repeat(64), createdAtUtc: '2026-10-01T10:00:00Z',
  commit: '123abc', confirmedAtUtc: '2026-10-02T10:00:00Z', deployedAtUtc: '' }
beforeEach(() => {
  vi.spyOn(toolJobApi, 'releases').mockResolvedValue([candidate, { ...candidate, kind: 'Minestom' }, { ...candidate, kind: 'Filebase' }, { ...candidate, kind: 'World' }])
})
async function selectMaintenanceVersions() {
  const labels = ['ゲームの版', 'マスタの版']
  if (screen.queryByLabelText('ワールドの版')) labels.push('ワールドの版')
  for (const label of labels) {
    const field = await screen.findByLabelText(label)
    await waitFor(() => expect(field).toBeEnabled())
    fireEvent.change(field, { target: { value: candidate.releaseId } })
  }
}

afterEach(() => vi.restoreAllMocks())

it('Dev の地図更新を実行履歴に表示し、対象ワールドと結果を開ける', async () => {
  const mapPlan = availablePlan({ toolId: 'world-map', worldId: 'arneria_island' })
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([{
    id: 'world-map-run', toolId: 'world-map', plan: mapPlan, status: 'succeeded',
    startedAtUtc: new Date().toISOString(), finishedAtUtc: new Date().toISOString(), exitCode: 0, prompt: null,
  }])
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  render(<DesktopToolWorkspace {...props} page="history" />)

  const row = await screen.findByRole('row', { name: /Dev の地図を更新/ })
  fireEvent.click(within(row).getByRole('button', { name: '詳細を表示' }))
  expect(screen.getByRole('heading', { name: '実行結果' })).toBeVisible()
  expect(screen.getByText('arneria_island')).toBeVisible()
  expect(await screen.findByText('出力されたログはありません。')).toBeVisible()
  expect(screen.getByRole('button', { name: 'ログをコピー' })).toBeDisabled()
})

it.each([
  { toolId: 'minestom', minestomUpdateMode: 'Update' },
  { toolId: 'minestom', minestomUpdateMode: 'KeepStopped' },
  { toolId: 'minestom', minestomUpdateMode: 'BuildOnly' },
  { toolId: 'minestom', minestomUpdateMode: 'RecoverOnly' },
  { toolId: '02' },
  { toolId: '03', serverAlreadyRunning: false, recovery: 'Auto' },
  { toolId: '12', networkTarget: 'All', networkMode: 'BuildOnly', skipTests: false },
] as const)('starts $toolId with its current settings before requesting a preview', async settings => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  const makePlan = vi.spyOn(toolJobApi, 'plan')
  const start = vi.spyOn(toolJobApi, 'start')
  const startDirect = vi.spyOn(toolJobApi, 'startDirect').mockResolvedValue({
    id: 'run', toolId: settings.toolId, plan: availablePlan({ toolId: settings.toolId }),
    status: 'succeeded', startedAtUtc: new Date().toISOString(), finishedAtUtc: new Date().toISOString(),
    exitCode: 0, prompt: null,
  })
  render(<DesktopToolWorkspace {...props} page={settings.toolId} />)

  if (settings.toolId === 'minestom') {
    fireEvent.change(screen.getByLabelText('実行方法'), { target: { value: settings.minestomUpdateMode } })
  }
  const action = screen.getByRole('button', { name: settings.toolId === '02' ? 'ホットスワップ' : '実行' })
  await waitFor(() => expect(action).toBeEnabled())
  fireEvent.click(action)
  await waitFor(() => expect(startDirect).toHaveBeenCalledExactlyOnceWith(expect.any(String), settings))
  expect(makePlan).not.toHaveBeenCalled()
  expect(start).not.toHaveBeenCalled()
  expect(screen.queryByRole('group', { name: '実行前の確認' })).not.toBeInTheDocument()
})

it('displays optional previews and sends updated settings, reusing the ID if a response is lost', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  const makePlan = vi.spyOn(toolJobApi, 'plan')
    .mockResolvedValueOnce(availablePlan({ workspaceMismatch: true }))
  let rejectStart: (reason: Error) => void = () => {}
  const startDirect = vi.spyOn(toolJobApi, 'startDirect')
    .mockImplementationOnce(() => new Promise((_resolve, reject) => { rejectStart = reject }))
    .mockRejectedValueOnce(new Error('現在の設定が実行条件を満たしていません。'))

  render(<DesktopToolWorkspace {...props} page="12" />)
  const action = screen.getByRole('button', { name: '実行' })
  const viewPlan = screen.getByRole('button', { name: '実行計画を表示' })
  await waitFor(() => expect(action).toBeEnabled())
  fireEvent.click(viewPlan)
  expect(await screen.findByText('編集ワークスペースと同期元が異なります。')).toBeVisible()
  expect(screen.queryByRole('group', { name: '実行前の確認' })).not.toBeInTheDocument()
  expect(makePlan).toHaveBeenCalledExactlyOnceWith({ toolId: '12', networkTarget: 'All', networkMode: 'BuildOnly', skipTests: false })
  expect(action).toBeEnabled()

  fireEvent.change(screen.getByLabelText('ビルド対象'), { target: { value: 'Lobby' } })
  expect(screen.queryByRole('heading', { name: '計画の詳細' })).not.toBeInTheDocument()
  fireEvent.click(action)
  fireEvent.click(action)
  expect(startDirect).toHaveBeenCalledExactlyOnceWith(expect.any(String), { toolId: '12', networkTarget: 'Lobby', networkMode: 'BuildOnly', skipTests: false })
  expect(action).toBeDisabled()

  await act(async () => rejectStart(new Error('応答を受信できませんでした。')))
  expect(await screen.findByRole('alert')).toHaveTextContent('応答を受信できませんでした。')
  fireEvent.click(action)
  expect(startDirect).toHaveBeenCalledTimes(2)
  expect(startDirect.mock.calls[1]).toEqual(startDirect.mock.calls[0])
  expect(await screen.findByRole('alert')).toHaveTextContent('現在の設定が実行条件を満たしていません。')
})

it('allows different tools to run together and reopen the correct run in a separate history pane', async () => {
  const run: ToolRun = {
    id: 'recent', toolId: '12', plan: availablePlan({ warnings: ['実行時の警告'] }), status: 'running',
    startedAtUtc: new Date().toISOString(), finishedAtUtc: null, exitCode: null, prompt: null,
  }
  const deploy: ToolRun = {
    ...run, id: 'deploy', toolId: '03', plan: availablePlan({ toolId: '03' }), status: 'waitingForInput',
    prompt: { id: 'dev-prompt', message: 'Dev の確認', choices: [{ value: 'continue', label: '続行' }] },
  }
  let currentRuns: ToolRun[] = []
  vi.spyOn(toolJobApi, 'runs').mockImplementation(async () => currentRuns)
  vi.spyOn(toolJobApi, 'logs').mockImplementation(async (_id, after) => ({ lines: [], next: after }))
  vi.spyOn(toolJobApi, 'startDirect').mockImplementation(async (_requestId, settings) => {
    const started = settings.toolId === '12' ? run : deploy
    currentRuns = [started, ...currentRuns]
    return started
  })
  const openHistory = vi.fn()
  const panes = <DesktopToolRunHistoryProvider enabled>
    <section aria-label="ビルド画面"><DesktopToolWorkspace {...props} page="12" onOpenHistory={openHistory} /></section>
    <section aria-label="Dev 更新画面"><DesktopToolWorkspace {...props} page="03" onOpenHistory={openHistory} /></section>
    <section aria-label="履歴画面"><DesktopToolWorkspace {...props} page="history" /></section>
  </DesktopToolRunHistoryProvider>

  render(panes)
  const build = within(screen.getByRole('region', { name: 'ビルド画面' }))
  const dev = within(screen.getByRole('region', { name: 'Dev 更新画面' }))
  const history = within(screen.getByRole('region', { name: '履歴画面' }))
  const action = build.getByRole('button', { name: '実行' })
  await waitFor(() => expect(action).toBeEnabled())
  fireEvent.click(action)
  expect(await build.findByText('実行時の警告')).toBeVisible()
  expect(action).toBeDisabled()
  const deployAction = dev.getByRole('button', { name: '実行' })
  expect(deployAction).toBeEnabled()
  fireEvent.click(deployAction)
  expect(await dev.findByText('Dev の確認')).toBeVisible()
  expect(deployAction).toBeDisabled()
  expect(build.queryByText('Dev の確認')).not.toBeInTheDocument()

  const buildHistoryLink = dev.getByRole('button', { name: /ネットワーク.*の実行履歴を表示/ })
  fireEvent.click(buildHistoryLink)
  expect(openHistory).toHaveBeenLastCalledWith('recent')
  expect(await history.findByRole('heading', { name: '実行時の計画' })).toBeVisible()
  expect(history.queryByText('Dev の確認')).not.toBeInTheDocument()
  fireEvent.click(history.getByRole('button', { name: '詳細を閉じる' }))
  expect(history.queryByRole('heading', { name: '実行時の計画' })).not.toBeInTheDocument()
  fireEvent.click(buildHistoryLink)
  expect(await history.findByRole('heading', { name: '実行時の計画' })).toBeVisible()
  fireEvent.click(build.getByRole('button', { name: /マスタ反映.*の実行履歴を表示/ }))
  expect(openHistory).toHaveBeenLastCalledWith('deploy')
  expect(await history.findByText('Dev の確認')).toBeVisible()
})

it('copies all fetched log batches in order and makes them selectable when clipboard access fails', async () => {
  const user = userEvent.setup()
  const writeText = vi.spyOn(window.navigator.clipboard, 'writeText')
    .mockResolvedValueOnce(undefined)
    .mockRejectedValueOnce(new Error('Clipboard unavailable'))
  const run: ToolRun = {
    id: 'build-log', toolId: 'minestom', plan: availablePlan({ toolId: 'minestom' }), status: 'running',
    startedAtUtc: new Date().toISOString(), finishedAtUtc: null, exitCode: null, prompt: null,
  }
  const secondRun: ToolRun = { ...run, id: 'second-log', toolId: '02' }
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([run, secondRun])
  vi.spyOn(toolJobApi, 'logs').mockImplementation(async (id, after) => {
    if (id === secondRun.id) return { lines: [], next: after }
    if (after === 0) return { lines: [
      { sequence: 1, stream: 'output', text: '  ビルドを開始' },
      { sequence: 2, stream: 'output', text: '' },
    ], next: 20 }
    if (after === 20) return { lines: [{ sequence: 3, stream: 'error', text: 'テスト失敗  ' }], next: 40 }
    return { lines: [], next: after }
  })
  render(<DesktopToolWorkspace {...props} page="history" />)

  const runRow = await screen.findByRole('row', { name: /Minestom Dev 更新/ })
  await user.click(within(runRow).getByRole('button', { name: '詳細を表示' }))
  expect(await screen.findByText('テスト失敗')).toBeVisible()
  const logText = '  ビルドを開始\n\nテスト失敗  \n'
  const copyButton = screen.getByRole('button', { name: 'ログをコピー' })
  await user.click(copyButton)
  expect(writeText).toHaveBeenCalledExactlyOnceWith(logText)
  expect(screen.getByText('ログをコピーしました。')).toBeVisible()

  await user.click(copyButton)
  const manualLog = screen.getByRole('textbox', { name: '手動コピー用のログ' })
  expect(manualLog).toHaveValue(logText)
  expect(manualLog).toHaveAttribute('readonly')
  const secondRunRow = screen.getByRole('row', { name: /ホットスワップ/ })
  await user.click(within(secondRunRow).getByRole('button', { name: '詳細を表示' }))
  expect(screen.queryByRole('textbox', { name: '手動コピー用のログ' })).not.toBeInTheDocument()
})

it('aborts the previous log read when switching to another run and ignores its late response', async () => {
  const build: ToolRun = {
    id: 'build', toolId: '12', plan: availablePlan(), status: 'running',
    startedAtUtc: new Date().toISOString(), finishedAtUtc: null, exitCode: null, prompt: null,
  }
  const deploy: ToolRun = { ...build, id: 'deploy', toolId: '03', plan: availablePlan({ toolId: '03' }) }
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([build, deploy])
  let completeBuildLog: (result: { lines: ToolLogLine[]; next: number }) => void = () => {}
  let buildSignal: AbortSignal | undefined
  vi.spyOn(toolJobApi, 'logs').mockImplementation(async (id, after, signal) => {
    if (id === 'build') {
      buildSignal = signal
      return new Promise(resolve => { completeBuildLog = resolve })
    }
    return { lines: after === 0 ? [{ sequence: 1, stream: 'output', text: '配布ログ' }] : [], next: 1 }
  })
  render(<DesktopToolWorkspace {...props} page="history" />)
  const [buildButton, deployButton] = await screen.findAllByRole('button', { name: '詳細を表示' })
  fireEvent.click(buildButton)
  await waitFor(() => expect(buildSignal?.aborted).toBe(false))
  fireEvent.click(deployButton)
  expect(await screen.findByText('配布ログ')).toBeVisible()
  expect(buildSignal?.aborted).toBe(true)
  await act(async () => completeBuildLog({ lines: [{ sequence: 1, stream: 'output', text: 'ビルドログ' }], next: 1 }))
  expect(screen.queryByText('ビルドログ')).not.toBeInTheDocument()
  expect(screen.getByText('配布ログ')).toBeVisible()
})

it('starts API and resource pack deployment only from its confirmed plan', async () => {
  let started: ToolRun[] = []
  vi.spyOn(toolJobApi, 'runs').mockImplementation(async () => started)
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  const deployment = availablePlan({
    toolId: '05',
    warnings: ['共有 API を使うサービスに影響します。'],
    paths: [{ label: 'API 配置', source: 'C:/fixture/publish', destination: 'C:/fixture/live-api' }],
    confirmations: [{ id: 'deploy', label: '配置先と共有 API の影響を確認した。' }],
  })
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValue(deployment)
  const direct = vi.spyOn(toolJobApi, 'startDirect')
  const start = vi.spyOn(toolJobApi, 'start').mockImplementation(async () => {
    const result: ToolRun = {
      id: '05-run', toolId: '05', plan: deployment, status: 'succeeded',
      startedAtUtc: new Date().toISOString(), finishedAtUtc: new Date().toISOString(), exitCode: 0, prompt: null,
    }
    started = [result]
    return result
  })
  render(<DesktopToolWorkspace {...props} page="05" release={candidate} />)

  const review = screen.getByRole('button', { name: '実行計画を確認' })
  const run = screen.getByRole('button', { name: '配布を開始' })
  expect(run).toBeDisabled()
  await waitFor(() => expect(review).toBeEnabled())
  fireEvent.click(review)
  expect(await screen.findByText('C:/fixture/live-api')).toBeVisible()
  expect(screen.getByText('共有 API を使うサービスに影響します。')).toBeVisible()
  expect(run).toBeDisabled()
  fireEvent.click(screen.getByRole('checkbox', { name: '配置先と共有 API の影響を確認した。' }))
  fireEvent.click(run)

  expect(await screen.findByRole('heading', { name: '実行結果' })).toBeVisible()
  expect(makePlan).toHaveBeenCalledExactlyOnceWith({ toolId: '05', apiReleaseId: candidate.releaseId })
  expect(start).toHaveBeenCalledExactlyOnceWith(deployment.id, ['deploy'])
  expect(direct).not.toHaveBeenCalled()
})

it('passes runMinestomAfter05 when only the Dev API follow-up is checked', async () => {
  let started: ToolRun[] = []
  vi.spyOn(toolJobApi, 'runs').mockImplementation(async () => started)
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  const deployment = availablePlan({
    toolId: 'api-resourcepack-dev',
    confirmations: [
      { id: 'deploy', label: '配置先と共有 API の影響を確認した。' },
      { id: 'minestomAfter05', label: 'Dev API・パックの配布成功後に Dev を停止・配布・再起動すること（無人・DEV-01 での実行）を確認した。' },
    ],
  })
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValue(deployment)
  const start = vi.spyOn(toolJobApi, 'start').mockImplementation(async () => {
    const result: ToolRun = {
      id: '05-auto-01-run', toolId: 'api-resourcepack-dev', plan: deployment, status: 'succeeded',
      startedAtUtc: new Date().toISOString(), finishedAtUtc: new Date().toISOString(), exitCode: 0, prompt: null,
    }
    started = [result]
    return result
  })
  render(<DesktopToolWorkspace {...props} page="api-resourcepack-dev" />)

  const checkbox = screen.getByRole('checkbox', { name: '配布成功後に Minestom Dev 更新を自動実行する' })
  expect(checkbox).not.toBeChecked()
  fireEvent.click(checkbox)
  expect(checkbox).toBeChecked()

  const review = screen.getByRole('button', { name: '実行計画を確認' })
  await waitFor(() => expect(review).toBeEnabled())
  fireEvent.click(review)

  fireEvent.click(await screen.findByRole('checkbox', { name: '配置先と共有 API の影響を確認した。' }))
  fireEvent.click(screen.getByRole('checkbox', { name: 'Dev API・パックの配布成功後に Dev を停止・配布・再起動すること（無人・DEV-01 での実行）を確認した。' }))
  fireEvent.click(screen.getByRole('button', { name: '配布を開始' }))

  expect(await screen.findByRole('heading', { name: '実行結果' })).toBeVisible()
  expect(makePlan).toHaveBeenCalledExactlyOnceWith({ toolId: 'api-resourcepack-dev', runMinestomAfter05: true })
  expect(start).toHaveBeenCalledExactlyOnceWith(deployment.id, ['deploy', 'minestomAfter05'])
})

it('defaults AstralArchitect to building only and starts deployment through a confirmed plan', async () => {
  let runs: ToolRun[] = []
  vi.spyOn(toolJobApi, 'runs').mockImplementation(async () => runs)
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  const buildPlan = availablePlan({ id: 'build', toolId: '09', confirmations: [] })
  const deployPlan = availablePlan({
    id: 'deploy', toolId: '09', confirmations: [{ id: 'deploy', label: '配置先を確認しました' }],
    paths: [{ label: 'JAR 配置', source: 'C:/fixture/dist/AstralArchitect-*.jar', destination: 'C:/fixture/plugins/AstralArchitect.jar' }],
  })
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValueOnce(buildPlan).mockResolvedValueOnce(deployPlan)
  const direct = vi.spyOn(toolJobApi, 'startDirect')
  const start = vi.spyOn(toolJobApi, 'start').mockImplementation(async () => {
    const run: ToolRun = {
      id: 'run', toolId: '09', plan: deployPlan, status: 'succeeded', startedAtUtc: new Date().toISOString(),
      finishedAtUtc: new Date().toISOString(), exitCode: 0, prompt: null,
    }
    runs = [run]
    return run
  })
  render(<DesktopToolWorkspace {...props} page="09" />)

  const action = screen.getByRole('button', { name: '実行' })
  const checkPlan = screen.getByRole('button', { name: '実行計画を確認' })
  const mode = screen.getByLabelText('実行方法')
  await waitFor(() => expect(checkPlan).toBeEnabled())
  expect(mode).toHaveValue('BuildOnly')
  expect(action).toBeDisabled()
  fireEvent.click(checkPlan)
  fireEvent.click(await screen.findByRole('checkbox', { name: '実行計画を確認しました' }))
  expect(action).toBeEnabled()

  fireEvent.change(mode, { target: { value: 'Deploy' } })
  expect(action).toBeDisabled()
  fireEvent.click(checkPlan)
  expect(await screen.findByText('C:/fixture/plugins/AstralArchitect.jar')).toBeVisible()
  fireEvent.click(screen.getByRole('checkbox', { name: '配置先を確認しました' }))
  fireEvent.click(action)
  expect(await screen.findByRole('heading', { name: '実行結果' })).toBeVisible()
  expect(makePlan).toHaveBeenNthCalledWith(1, { toolId: '09', architectMode: 'BuildOnly' })
  expect(makePlan).toHaveBeenNthCalledWith(2, { toolId: '09', architectMode: 'Deploy' })
  expect(start).toHaveBeenCalledExactlyOnceWith('deploy', ['deploy'])
  expect(direct).not.toHaveBeenCalled()
})

it('requires a separate confirmation before starting a Web site deployment', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  const deployment = availablePlan({
    id: 'web-deploy', toolId: '06',
    paths: [{ label: 'Web 配布', source: 'C:/fixture/web-publish', destination: 'C:/fixture/live-web' }],
    warnings: ['配布中は対象の Web サイトが一時停止します。'],
    confirmations: [{ id: 'deploy', label: '配布先と対象サイトの一時停止による影響を確認した。' }],
  })
  const makePlan = vi.spyOn(toolJobApi, 'plan')
    .mockResolvedValueOnce(availablePlan({ toolId: '06' }))
    .mockResolvedValueOnce(deployment)
  const start = vi.spyOn(toolJobApi, 'start').mockRejectedValue(new Error('配布結果を取得できません。'))
  const direct = vi.spyOn(toolJobApi, 'startDirect')
  render(<DesktopToolWorkspace {...props} page="06" />)

  const action = screen.getByRole('button', { name: '実行' })
  const review = screen.getByRole('button', { name: '実行計画を確認' })
  const mode = screen.getByLabelText('実行方法')
  expect(mode).toHaveValue('BuildOnly')
  await waitFor(() => expect(review).toBeEnabled())
  fireEvent.click(review)
  fireEvent.click(await screen.findByRole('checkbox', { name: '出力先を確認しました' }))
  expect(action).toBeEnabled()

  fireEvent.change(mode, { target: { value: 'Deploy' } })
  expect(action).toBeDisabled()
  fireEvent.click(review)
  expect(await screen.findByText('C:/fixture/live-web')).toBeVisible()
  expect(action).toBeDisabled()
  fireEvent.click(screen.getByRole('checkbox', { name: '配布先と対象サイトの一時停止による影響を確認した。' }))
  fireEvent.click(action)
  expect(await screen.findByRole('alert')).toHaveTextContent('配布結果を取得できません。')
  expect(makePlan).toHaveBeenNthCalledWith(1, { toolId: '06', webMode: 'BuildOnly' })
  expect(makePlan).toHaveBeenNthCalledWith(2, { toolId: '06', webMode: 'Deploy' })
  expect(start).toHaveBeenCalledExactlyOnceWith('web-deploy', ['deploy'])
  expect(direct).not.toHaveBeenCalled()
})

const stale = () => new ApiError('計画が失効しました。', 409, { code: 'tool_plan_stale', detail: 'Web の配布設定が更新されました。' })

async function startReviewedWeb() {
  const review = screen.getByRole('button', { name: '実行計画を確認' })
  await waitFor(() => expect(review).toBeEnabled())
  fireEvent.change(screen.getByLabelText('実行方法'), { target: { value: 'Deploy' } })
  fireEvent.click(review)
  fireEvent.click(await screen.findByRole('checkbox', { name: '出力先を確認しました' }))
  fireEvent.click(screen.getByRole('button', { name: '実行' }))
}

it('計画失効時だけ一度再取得し、前回の結果と区別して確認をやり直す', async () => {
  const original = availablePlan({ toolId: '06' })
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([{
    id: 'old', toolId: '06', plan: original, status: 'succeeded', startedAtUtc: new Date().toISOString(),
    finishedAtUtc: new Date().toISOString(), exitCode: 0, logPath: null, prompt: null,
  }])
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValueOnce(original)
    .mockResolvedValueOnce(availablePlan({ toolId: '06', id: 'new', summary: ['更新後の配布先'] }))
  const start = vi.spyOn(toolJobApi, 'start').mockRejectedValueOnce(stale()).mockRejectedValueOnce(new Error('テスト停止'))
  render(<DesktopToolWorkspace {...props} page="06" />)
  await startReviewedWeb()
  expect(await screen.findByText('更新後の配布先')).toBeVisible()
  expect(screen.getByRole('status')).toHaveTextContent('Web の配布設定が更新されました。 最新の計画を取得しました。内容を再確認してください。')
  expect(screen.getByText(/前回の実行結果/)).toBeVisible()
  expect(screen.queryByRole('heading', { name: '実行結果' })).not.toBeInTheDocument()
  expect(makePlan).toHaveBeenCalledTimes(2)
  expect(makePlan).toHaveBeenLastCalledWith({ toolId: '06', webMode: 'Deploy' })
  expect(start).toHaveBeenCalledTimes(1)
  const check = screen.getByRole('checkbox', { name: '出力先を確認しました' })
  expect(check).not.toBeChecked()
  expect(screen.getByRole('button', { name: '実行' })).toBeDisabled()
  fireEvent.click(check)
  fireEvent.click(screen.getByRole('button', { name: '実行' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('テスト停止')
  expect(start).toHaveBeenLastCalledWith('new', ['artifacts'])
})

it('計画再取得の失敗時に古い確認を戻さず、再試行もしない', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValueOnce(availablePlan({ toolId: '06' }))
    .mockRejectedValueOnce(new Error('読み取りに失敗しました。'))
  const start = vi.spyOn(toolJobApi, 'start').mockRejectedValue(stale())
  render(<DesktopToolWorkspace {...props} page="06" />)
  await startReviewedWeb()
  expect(await screen.findByRole('alert')).toHaveTextContent('Web の配布設定が更新されました。 最新の計画を取得できませんでした。読み取りに失敗しました。')
  expect(makePlan).toHaveBeenCalledTimes(2)
  expect(start).toHaveBeenCalledTimes(1)
  expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: '実行' })).toBeDisabled()
})

it('別の409では自動再取得しない', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValue(availablePlan({ toolId: '06' }))
  vi.spyOn(toolJobApi, 'start').mockRejectedValue(new ApiError('実行中です。', 409, { code: 'tool_busy' }))
  render(<DesktopToolWorkspace {...props} page="06" />)
  await startReviewedWeb()
  expect(await screen.findByRole('alert')).toHaveTextContent('実行中です。')
  expect(makePlan).toHaveBeenCalledTimes(1)
})

it('再取得中に別タブへ移動したら戻っても遅れた計画を表示しない', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  let resolve!: (value: ToolPlan) => void
  const pending = new Promise<ToolPlan>(done => { resolve = done })
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValueOnce(availablePlan({ toolId: '06' })).mockReturnValueOnce(pending)
  const start = vi.spyOn(toolJobApi, 'start').mockRejectedValue(stale())
  const view = render(<DesktopToolWorkspace {...props} page="06" />)
  await startReviewedWeb()
  await waitFor(() => expect(makePlan).toHaveBeenCalledTimes(2))
  view.rerender(<DesktopToolWorkspace {...props} page="history" />)
  view.rerender(<DesktopToolWorkspace {...props} page="06" />)
  await act(async () => { resolve(availablePlan({ toolId: '06', id: 'delayed', summary: ['遅れて届いた計画'] })); await pending })
  expect(screen.queryByText('遅れて届いた計画')).not.toBeInTheDocument()
  expect(screen.queryByText(/最新の計画を取得しました/)).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: '実行' })).toBeDisabled()
  expect(start).toHaveBeenCalledTimes(1)
})

it('requires plan review and confirmation when network build is set to Deploy', async () => {
  let runs: ToolRun[] = []
  vi.spyOn(toolJobApi, 'runs').mockImplementation(async () => runs)
  vi.spyOn(toolJobApi, 'logs').mockResolvedValue({ lines: [], next: 0 })
  const deployPlan = availablePlan({
    id: 'network-deploy', toolId: '12',
    paths: [{ label: 'AstralRecordProxy 配置', source: 'C:/fixture/output/AstralRecordProxy.jar', destination: '\\\\MC-01\\mc-01\\00_Proxy\\plugins\\AstralRecordProxy.jar' }],
    confirmations: [{ id: 'deploy', label: '対象プラグインの配置先を確認した。' }],
  })
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValue(deployPlan)
  const direct = vi.spyOn(toolJobApi, 'startDirect')
  const start = vi.spyOn(toolJobApi, 'start').mockImplementation(async () => {
    const run: ToolRun = {
      id: 'net-run', toolId: '12', plan: deployPlan, status: 'succeeded', startedAtUtc: new Date().toISOString(),
      finishedAtUtc: new Date().toISOString(), exitCode: 0, prompt: null,
    }
    runs = [run]
    return run
  })
  render(<DesktopToolWorkspace {...props} page="12" />)

  const mode = screen.getByLabelText('実行方法')
  expect(mode).toHaveValue('BuildOnly')
  fireEvent.change(mode, { target: { value: 'Deploy' } })
  fireEvent.change(screen.getByLabelText('ビルド対象'), { target: { value: 'Proxy' } })
  const action = screen.getByRole('button', { name: '実行' })
  const checkPlan = screen.getByRole('button', { name: '実行計画を確認' })
  expect(action).toBeDisabled()
  await waitFor(() => expect(checkPlan).toBeEnabled())
  fireEvent.click(checkPlan)
  expect(await screen.findByText('\\\\MC-01\\mc-01\\00_Proxy\\plugins\\AstralRecordProxy.jar')).toBeVisible()
  expect(action).toBeDisabled()
  fireEvent.click(screen.getByRole('checkbox', { name: '対象プラグインの配置先を確認した。' }))
  fireEvent.click(action)
  expect(await screen.findByRole('heading', { name: '実行結果' })).toBeVisible()
  expect(makePlan).toHaveBeenCalledExactlyOnceWith({ toolId: '12', networkTarget: 'Proxy', networkMode: 'Deploy', skipTests: false })
  expect(start).toHaveBeenCalledExactlyOnceWith('network-deploy', ['deploy'])
  expect(direct).not.toHaveBeenCalled()
})

it('sends the confirmed plan and typed response, and opens the completed run in history', async () => {
  const runPlan = availablePlan({
    toolId: '16', summary: ['Dev → Prod 配布と起動確認'], confirmations: [{ id: 'serversStopped', label: 'サーバーを停止しました' }],
  })
  const waiting: ToolRun = {
    id: 'run', toolId: '16', plan: runPlan, status: 'waitingForInput',
    startedAtUtc: new Date().toISOString(), finishedAtUtc: null, exitCode: null,
    prompt: { id: 'check', message: '処理を続行しますか？', choices: [{ value: 'continue', label: '続行' }] },
  }
  let currentRuns: ToolRun[] = []
  vi.spyOn(toolJobApi, 'runs').mockImplementation(async () => currentRuns)
  vi.spyOn(toolJobApi, 'maintenanceOptions').mockResolvedValue(maintenanceCatalog)
  vi.spyOn(toolJobApi, 'plan').mockResolvedValue(runPlan)
  const direct = vi.spyOn(toolJobApi, 'startDirect')
  const start = vi.spyOn(toolJobApi, 'start').mockImplementation(async () => {
    currentRuns = [waiting]
    return waiting
  })
  const input = vi.spyOn(toolJobApi, 'input').mockImplementation(async () => {
    currentRuns = [{ ...waiting, status: 'succeeded', finishedAtUtc: new Date().toISOString(), exitCode: 0, prompt: null }]
  })
  vi.spyOn(toolJobApi, 'logs').mockImplementation(async (_id, after) => after === 0
    ? { lines: [{ sequence: 1, stream: 'output', text: '配布完了' }], next: 1 }
    : { lines: [], next: after })
  const view = render(<DesktopToolWorkspace {...props} page="16" />)
  const action = screen.getByRole('button', { name: '配布を開始' })
  const checkPlan = screen.getByRole('button', { name: '実行計画を確認' })
  await screen.findByRole('checkbox', { name: /Minestom サーバー本体/ })
  await selectMaintenanceVersions()
  await waitFor(() => expect(checkPlan).toBeEnabled())
  expect(action).toBeDisabled()
  fireEvent.click(checkPlan)
  const checkbox = await screen.findByRole('checkbox', { name: 'サーバーを停止しました' })
  expect(action).toBeDisabled()
  fireEvent.click(checkbox)
  fireEvent.change(screen.getByLabelText('マスタ投入 (seed)'), { target: { value: 'Disable' } })
  expect(action).toBeDisabled()
  expect(checkbox).not.toBeInTheDocument()
  fireEvent.click(checkPlan)
  fireEvent.click(await screen.findByRole('checkbox', { name: 'サーバーを停止しました' }))
  fireEvent.click(action)
  expect(await screen.findByText('処理を続行しますか？')).toBeVisible()
  expect(start).toHaveBeenCalledExactlyOnceWith('plan', ['serversStopped'])
  expect(direct).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: '続行' }))
  expect(await screen.findByRole('heading', { name: '実行結果' })).toBeVisible()
  expect(input).toHaveBeenCalledExactlyOnceWith('run', 'check', 'continue')

  fireEvent.click(screen.getByRole('button', { name: '実行履歴を見る' }))
  view.rerender(<DesktopToolWorkspace {...props} page="history" />)
  expect(screen.getByRole('cell', { name: 'メンテナンス配布' })).toBeVisible()
  expect(await screen.findByText('配布完了')).toBeVisible()
  expect(screen.getByRole('heading', { name: '実行時の計画' })).toBeVisible()
})

it('plans dev-to-prod maintenance with fine-grained item and workflow selections', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  vi.spyOn(toolJobApi, 'maintenanceOptions').mockResolvedValue(maintenanceCatalog)
  const makePlan = vi.spyOn(toolJobApi, 'plan').mockResolvedValue(availablePlan({
    toolId: '16', confirmations: [{ id: 'serversStopped', label: 'サーバーを停止しました' }],
  }))
  render(<DesktopToolWorkspace {...props} page="16" />)

  const serverJar = await screen.findByRole('checkbox', { name: /Minestom サーバー本体/ })
  const lang = screen.getByRole('checkbox', { name: /多言語辞書/ })
  const scripts = screen.getByRole('checkbox', { name: /TypeScript スキルバンドル/ })
  const textDisplays = screen.getByRole('checkbox', { name: /テキストディスプレイ/ })
  const world = screen.getByRole('checkbox', { name: /hub\/skill_tree/ })
  const sync = screen.getByRole('checkbox', { name: /ワールド配置 DB 同期/ })
  expect(serverJar).toBeChecked()
  expect(lang).toBeChecked()
  expect(scripts).toBeChecked()
  expect(textDisplays).toBeChecked()
  expect(sync).toBeChecked()
  expect(world).not.toBeChecked()

  fireEvent.click(lang)
  fireEvent.click(scripts)
  fireEvent.click(textDisplays)
  fireEvent.click(sync)
  await selectMaintenanceVersions()
  fireEvent.click(screen.getByRole('button', { name: '実行計画を確認' }))
  const confirm = await screen.findByRole('checkbox', { name: 'サーバーを停止しました' })
  expect(makePlan).toHaveBeenLastCalledWith({
    toolId: '16',
    recovery: 'Auto',
    seedMasterData: 'Config',
    workflowMode: 'Full',
    minestomReleaseId: candidate.releaseId, filebaseReleaseId: candidate.releaseId,
    distributionSelection: ['runtime-server-jar'],
    distributionConfigurationDigest: maintenanceCatalog.configurationDigest,
  })
  fireEvent.click(confirm)
  expect(screen.getByRole('button', { name: '配布を開始' })).toBeEnabled()

  fireEvent.click(screen.getByRole('button', { name: '全解除' }))
  expect(confirm).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: '実行計画を確認' })).toBeDisabled()
  expect(screen.getByRole('button', { name: '配布を開始' })).toBeDisabled()

  fireEvent.click(screen.getByRole('button', { name: '全選択' }))
  expect(world).toBeChecked()
  expect(serverJar).toBeChecked()

  fireEvent.click(screen.getByRole('button', { name: '前回の選択を適用' }))
  expect(serverJar).toBeChecked()
  expect(world).toBeChecked()
  expect(lang).not.toBeChecked()
  expect(screen.getByLabelText('実行フロー')).toHaveValue('DeployOnly')
  expect(screen.queryByLabelText('マスタ投入 (seed)')).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: '実行計画を確認' })).toBeDisabled()
  fireEvent.change(screen.getByLabelText('ワールドの版'), { target: { value: candidate.releaseId } })
  fireEvent.click(screen.getByRole('button', { name: '実行計画を確認' }))
  await waitFor(() => expect(makePlan).toHaveBeenLastCalledWith({
    toolId: '16',
    recovery: 'Auto',
    seedMasterData: 'Config',
    workflowMode: 'DeployOnly',
    minestomReleaseId: candidate.releaseId, worldReleaseId: candidate.releaseId,
    distributionSelection: ['runtime-server-jar', 'world-hub-skill-tree'],
    distributionConfigurationDigest: maintenanceCatalog.configurationDigest,
  }))
})

it('retries distribution discovery and clears choices when the configuration changes', async () => {
  vi.spyOn(toolJobApi, 'runs').mockResolvedValue([])
  vi.spyOn(toolJobApi, 'plan').mockResolvedValue(availablePlan({ toolId: '16' }))
  vi.spyOn(toolJobApi, 'maintenanceOptions')
    .mockRejectedValueOnce(new Error('配布設定を確認してください。'))
    .mockResolvedValueOnce(maintenanceCatalog)
    .mockResolvedValueOnce({ ...maintenanceCatalog, configurationDigest: 'B'.repeat(64), savedSelection: null })
  render(<DesktopToolWorkspace {...props} page="16" />)

  expect(await screen.findByRole('alert')).toHaveTextContent('配布設定を確認してください。')
  expect(screen.getByRole('button', { name: '実行計画を確認' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: '再取得' }))
  expect(await screen.findByRole('checkbox', { name: /Minestom サーバー本体/ })).toBeChecked()
  await selectMaintenanceVersions()

  fireEvent.click(screen.getByRole('button', { name: '実行計画を確認' }))
  const confirmation = await screen.findByRole('checkbox', { name: '出力先を確認しました' })
  fireEvent.click(confirmation)
  expect(screen.getByRole('button', { name: '配布を開始' })).toBeEnabled()
  fireEvent.click(screen.getByRole('button', { name: '候補を再取得' }))
  expect(confirmation).not.toBeInTheDocument()
  expect(await screen.findByRole('checkbox', { name: /Minestom サーバー本体/ })).not.toBeChecked()
  expect(screen.getByText('配布設定が変わりました。配布対象を選び直してください。')).toBeVisible()
  expect(screen.getByRole('button', { name: '実行計画を確認' })).toBeDisabled()
  expect(screen.queryByRole('button', { name: '前回の選択を適用' })).not.toBeInTheDocument()
})
