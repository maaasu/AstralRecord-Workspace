import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { ApiError } from '../api/editorApi'
import { gitApi, type GitChange, type GitCommitInfo, type GitStatus } from '../api/gitApi'
import { GitWorkspace } from './GitWorkspace'

const edited = '40_filebase/アイテム.yml'
const other = 'README.md'
const head = 'a'.repeat(40)
const parent = 'b'.repeat(40)
const file = (path: string, kind = 'M'): GitChange => ({ path, kind, originalPath: null, blockedReason: null })
const status = (overrides?: Partial<GitStatus>): GitStatus => ({
  workspaceRoot: 'C:/fixture', head, branch: 'develop', commitBlockedReason: null,
  staged: [file(edited), file(other)], unstaged: [file(edited)], revision: 'index1', ...overrides,
})
const messageBox = () => screen.getByRole('textbox', { name: 'コミットメッセージ' })
const complete = () => screen.getByRole('button', { name: 'ローカルにコミット' })
const generate = () => screen.getByRole('button', { name: 'AI で文案を生成' })
const checkbox = (path: string) => screen.getByRole('checkbox', { name: path + ' をコミット対象にする' })

beforeEach(() => {
  vi.spyOn(gitApi, 'status').mockResolvedValue(status())
  vi.spyOn(gitApi, 'diff').mockResolvedValue({ text: '@@ -4 +4 @@\n-前の名前\n+<b>新しい名前</b>\n', truncated: false })
  vi.spyOn(gitApi, 'generateMessage').mockResolvedValue({ message: 'fix: アイテム名を修正' })
  vi.spyOn(gitApi, 'commit').mockResolvedValue({ hash: 'c'.repeat(40), subject: 'fix: アイテム名を修正' })
})

afterEach(() => vi.restoreAllMocks())

it('uses the selected staged file for the draft and the commit, and keeps other staged files outside the request', async () => {
  render(<GitWorkspace active hasUnsavedChanges={false} />)
  await screen.findByRole('checkbox', { name: edited + ' をコミット対象にする' })
  expect(checkbox(edited)).not.toBeChecked()
  expect(checkbox(other)).not.toBeChecked()
  expect(generate()).toBeDisabled()
  expect(complete()).toBeDisabled()
  const diff = await screen.findByText('+<b>新しい名前</b>')
  expect(diff.closest('.git-diff-line')).toHaveClass('added')
  expect(diff.querySelector('b')).toBeNull()
  expect(gitApi.diff).toHaveBeenCalledWith({ source: 'staged', path: edited, revision: 'index1' }, expect.any(AbortSignal))
  const unstaged = within(screen.getByRole('region', { name: '未ステージ' }))
  fireEvent.click(unstaged.getByRole('button', { name: /アイテム\.yml$/, pressed: false }))
  expect(gitApi.diff).toHaveBeenLastCalledWith({ source: 'unstaged', path: edited }, expect.any(AbortSignal))
  fireEvent.click(checkbox(edited))
  fireEvent.click(generate())
  await waitFor(() => expect(messageBox()).toHaveValue('fix: アイテム名を修正'))
  const onlyEdited = { paths: [edited], revision: 'index1' }
  expect(gitApi.generateMessage).toHaveBeenCalledWith(onlyEdited)
  vi.mocked(gitApi.status).mockResolvedValue(status({ staged: [file(other)], revision: 'index2' }))
  fireEvent.click(complete())
  await screen.findByText(/コミットしました。/)
  expect(gitApi.commit).toHaveBeenCalledWith(onlyEdited, 'fix: アイテム名を修正')
  expect(await screen.findByRole('checkbox', { name: other + ' をコミット対象にする' })).not.toBeChecked()
  expect(screen.queryByRole('checkbox', { name: edited + ' をコミット対象にする' })).not.toBeInTheDocument()
})

it('rechecks staged selections after a refresh and requires reviewing a draft after the revision changes', async () => {
  render(<GitWorkspace active hasUnsavedChanges={false} />)
  fireEvent.click(await screen.findByRole('checkbox', { name: edited + ' をコミット対象にする' }))
  fireEvent.click(generate())
  await waitFor(() => expect(messageBox()).toHaveValue('fix: アイテム名を修正'))
  vi.mocked(gitApi.status).mockResolvedValue(status({ revision: 'index2' }))
  fireEvent.click(screen.getByRole('button', { name: '更新' }))
  expect(await screen.findByRole('checkbox', { name: edited + ' をコミット対象にする' })).not.toBeChecked()
  await waitFor(() => expect(gitApi.diff).toHaveBeenLastCalledWith({ source: 'staged', path: edited, revision: 'index2' }, expect.any(AbortSignal)))
  fireEvent.click(checkbox(edited))
  expect(complete()).toBeDisabled()
  expect(screen.getByText(/コミット対象が変わりました/)).toBeVisible()
  fireEvent.change(messageBox(), { target: { value: 'fix: 更新後のアイテム名を修正' } })
  expect(complete()).toBeEnabled()
})

it('stages one file and offers to remove a prohibited file from the index', async () => {
  const prohibited = { ...file('.env', 'A'), blockedReason: 'コミット対象外です。' }
  vi.mocked(gitApi.status).mockResolvedValue(status({ staged: [prohibited] }))
  const setStaged = vi.spyOn(gitApi, 'setStaged').mockImplementation(async (_path, staged) => {
    vi.mocked(gitApi.status).mockResolvedValue(staged
      ? status({ staged: [prohibited, file(edited)], unstaged: [], revision: 'index2' })
      : status({ staged: [file(edited)], unstaged: [{ ...prohibited, kind: '?' }], revision: 'index3' }))
  })
  render(<GitWorkspace active hasUnsavedChanges={false} />)
  fireEvent.click(await screen.findByRole('button', { name: edited + ' をステージする' }))
  expect(await screen.findByRole('checkbox', { name: edited + ' をコミット対象にする' })).not.toBeChecked()
  expect(setStaged).toHaveBeenLastCalledWith(edited, true)
  expect(checkbox(prohibited.path)).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: prohibited.path + ' をステージから外す' }))
  expect(await screen.findByRole('button', { name: prohibited.path + ' をステージする' })).toBeDisabled()
  expect(setStaged).toHaveBeenLastCalledWith(prohibited.path, false)
})

it('blocks commits and draft requests while the editor has unsaved data and allows manual entry when AI is unavailable', async () => {
  const panel = render(<GitWorkspace active hasUnsavedChanges />)
  fireEvent.click(await screen.findByRole('checkbox', { name: edited + ' をコミット対象にする' }))
  fireEvent.change(messageBox(), { target: { value: 'fix: 変更を保存' } })
  expect(screen.getByText(/編集中の内容を保存すると/)).toBeVisible()
  expect(generate()).toBeDisabled()
  expect(complete()).toBeDisabled()
  vi.mocked(gitApi.generateMessage).mockRejectedValue(new ApiError('OpenAI API キーを設定してください。', 409))
  panel.rerender(<GitWorkspace active hasUnsavedChanges={false} />)
  fireEvent.click(await screen.findByRole('button', { name: 'AI で文案を生成' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('OpenAI API キーを設定してください。')
  await waitFor(() => expect(complete()).toBeEnabled())
  expect(messageBox()).toHaveValue('fix: 変更を保存')
})

it('shows the selected commit and its own file diff and switches the history scope', async () => {
  const commits: GitCommitInfo[] = [
    { hash: head, subject: 'マージしました', author: '編集者', authoredAt: '2026-11-25T03:00:00Z', parents: [parent, 'd'.repeat(40)], refs: ['HEAD -> develop'] },
    { hash: parent, subject: '名前を更新しました', author: '編集者', authoredAt: '2026-11-25T02:00:00Z', parents: [], refs: ['tag: v1'] },
  ]
  vi.spyOn(gitApi, 'history').mockResolvedValue({ commits, hasMore: true })
  vi.spyOn(gitApi, 'details').mockImplementation(async hash => {
    const commit = commits.find(item => item.hash === hash)!
    return { commit, message: commit.subject, files: [file(hash === head ? other : edited)] }
  })
  render(<GitWorkspace active hasUnsavedChanges={false} />)
  fireEvent.click(screen.getByRole('button', { name: 'コミット履歴' }))
  const graph = within(await screen.findByRole('region', { name: 'コミットグラフ' }))
  expect(graph.getByText('HEAD -> develop')).toBeVisible()
  expect(graph.getByText('tag: v1')).toBeVisible()
  expect(screen.getByText(/破線は表示範囲外の親コミット/)).toBeVisible()
  fireEvent.click(graph.getByRole('button', { name: /名前を更新しました/ }))
  const details = within(await screen.findByRole('region', { name: 'コミット詳細' }))
  expect(details.getByRole('heading', { name: '名前を更新しました' })).toBeVisible()
  await waitFor(() => expect(gitApi.diff).toHaveBeenLastCalledWith({ source: 'commit', commit: parent, path: edited }, expect.any(AbortSignal)))
  fireEvent.click(graph.getByRole('button', { name: 'さらに表示' }))
  expect(gitApi.history).toHaveBeenLastCalledWith('all', 200, expect.any(AbortSignal))
  fireEvent.change(screen.getByLabelText('表示範囲'), { target: { value: 'current' } })
  expect(gitApi.history).toHaveBeenLastCalledWith('current', 100, expect.any(AbortSignal))
})
