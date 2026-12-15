import { useRef, useState } from 'react'
import { ApiError } from '../api/editorApi'
import { gitApi, type GitChange, type GitSelection, type GitWorkingSource } from '../api/gitApi'
import { GitChangeList } from './GitChangeList'
import { GitDiffPanel } from './GitDiffPanel'
import { GitHistoryView } from './GitHistory'
import { gitErrorMessage, useGitQuery } from './useGitQuery'
import './gitWorkspace.css'

const commitFileLimit = 200
const commitMessageLimit = 4000
const emptyPaths: string[] = []
type Operation = 'stage' | 'message' | 'commit'
type PickedFile = { source: GitWorkingSource; path: string }

export function GitWorkspace({ active, hasUnsavedChanges }: { active: boolean; hasUnsavedChanges: boolean }) {
  const [view, setView] = useState<'working' | 'history'>('working')
  const [reload, setReload] = useState(0)
  const [pickedFile, setPickedFile] = useState<PickedFile>()
  const [selection, setSelection] = useState<GitSelection>()
  const [message, setMessage] = useState('')
  const [messageSource, setMessageSource] = useState<string>()
  const [pending, setPending] = useState<Operation>()
  const actionInProgress = useRef(false)
  const [error, setError] = useState('')
  const [success, setSuccess] = useState('')
  const version = 2 * reload + Number(hasUnsavedChanges)
  const query = useGitQuery(gitApi.status, version, active)
  const status = query.value
  const hasChanges = Boolean(status?.staged.length || status?.unstaged.length)
  const refresh = () => setReload(current => current + 1)
  const paths = selection && selection.revision === status?.revision ? selection.paths : emptyPaths
  const selectedFile = status && (pickedFile && status[pickedFile.source].some(file => file.path === pickedFile.path)
    ? pickedFile
    : status.staged.length ? { source: 'staged' as const, path: status.staged[0].path }
      : status.unstaged.length ? { source: 'unstaged' as const, path: status.unstaged[0].path } : undefined)
  const eligiblePaths = status?.staged.filter(file => !file.blockedReason).map(file => file.path) ?? emptyPaths
  const request = status && paths.length > 0 ? { paths, revision: status.revision } : undefined
  const requestKey = request && JSON.stringify([request.revision, [...request.paths].sort()])
  const staleMessage = messageSource !== undefined && messageSource !== requestKey
  const gitDisabled = Boolean(pending || status?.commitBlockedReason)
  const canWriteCommit = Boolean(request && !gitDisabled && !hasUnsavedChanges)

  async function runOperation(kind: Operation, run: () => Promise<void>) {
    if (actionInProgress.current) return
    actionInProgress.current = true
    setPending(kind)
    setError('')
    setSuccess('')
    try {
      await run()
      if (kind !== 'message') refresh()
    } catch (reason) {
      setError(gitErrorMessage(reason))
      if (kind !== 'message' || (reason instanceof ApiError && reason.status === 409)) refresh()
    } finally {
      actionInProgress.current = false
      setPending(undefined)
    }
  }

  function setPaths(next: string[]) {
    if (!status) return
    if (next.length > commitFileLimit) {
      setError('一度に選べるファイルは ' + commitFileLimit + ' 件までです。')
      return
    }
    setSelection({ revision: status.revision, paths: next })
    setError('')
  }

  function stage(path: string, staged: boolean) {
    void runOperation('stage', async () => {
      await gitApi.setStaged(path, staged)
      setPickedFile({ source: staged ? 'staged' : 'unstaged', path })
    })
  }

  function proposeMessage() {
    if (!request || !canWriteCommit) return
    void runOperation('message', async () => {
      const result = await gitApi.generateMessage(request)
      setMessage(result.message)
      setMessageSource(requestKey)
    })
  }

  function commit() {
    if (!request || !canWriteCommit || staleMessage || !message.trim()) return
    void runOperation('commit', async () => {
      const result = await gitApi.commit(request, message.trim())
      setMessage('')
      setMessageSource(undefined)
      setSelection(undefined)
      setSuccess('コミットしました。 ' + result.hash.slice(0, 8) + ' · ' + result.subject)
    })
  }

  function changeList(label: string, source: GitWorkingSource, files: GitChange[]) {
    return <GitChangeList label={label} files={files}
      selectedPath={selectedFile?.source === source ? selectedFile.path : undefined}
      onSelect={path => setPickedFile({ source, path })}
      staging={{ staged: source === 'staged', onChange: path => stage(path, source === 'unstaged') }}
      checkedPaths={paths} onTogglePath={source === 'staged' ? path => {
        setPaths(paths.includes(path) ? paths.filter(item => item !== path) : [...paths, path])
      } : undefined}
      disabled={gitDisabled} />
  }

  return <section className="git-workspace" aria-label="Git 管理">
    <header className="git-workspace-header">
      <div className="git-repository">
        <h1>Git 管理</h1>
        {status && <div className="git-repository-context">
          <span className="git-branch" title={status.branch ?? undefined}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 8v8m12-8c0 4-3 4-6 4H6" /><circle cx="6" cy="5" r="3" /><circle cx="6" cy="19" r="3" /><circle cx="18" cy="5" r="3" /></svg>
            {status.branch ?? 'HEAD 分離状態'}
          </span>
          {status.head && <code title={status.head}>{status.head.slice(0, 8)}</code>}
          <span className="git-root" title={status.workspaceRoot}>{status.workspaceRoot}</span>
        </div>}
      </div>
      <button type="button" className="button compact" disabled={Boolean(pending)}
        onClick={refresh}>更新</button>
    </header>
    <div className="git-view-switch" role="group" aria-label="Git の表示">
      <button type="button" aria-pressed={view === 'working'} onClick={() => setView('working')}>作業ツリー</button>
      <button type="button" aria-pressed={view === 'history'} onClick={() => setView('history')}>コミット履歴</button>
    </div>
    <div className="git-view git-working-view" hidden={view !== 'working'}>
      {query.loading && <p className="git-empty" role="status">作業ツリーを読み込んでいます…</p>}
      {query.error && <p className="git-notice git-error" role="alert">{query.error}</p>}
      {error && <p className="git-notice git-error" role="alert">{error}</p>}
      {success && <p className="git-notice git-success" role="status">{success}</p>}
      {status?.commitBlockedReason && <p className="git-notice git-warning" role="status">{status.commitBlockedReason}</p>}
      {status && hasUnsavedChanges && <p className="git-notice git-warning" role="status">編集中の内容を保存すると、コミットと AI 文案の作成ができます。</p>}
      {status && !hasChanges && <p className="git-empty">作業ツリーに変更はありません。</p>}
      {status && hasChanges && <>
        <div className="git-split git-working-split">
          <div className="git-change-groups">
            {changeList('ステージ済み', 'staged', status.staged)}
            {changeList('未ステージ', 'unstaged', status.unstaged)}
          </div>
          <GitDiffPanel target={selectedFile && (selectedFile.source === 'staged'
            ? { source: 'staged', path: selectedFile.path, revision: status.revision }
            : { source: 'unstaged', path: selectedFile.path })} version={version} active={active && view === 'working'} />
        </div>
        <form className="git-commit-form" onSubmit={event => { event.preventDefault(); commit() }}>
          <div className="git-commit-form-heading">
            <label htmlFor="git-commit-message">コミットメッセージ</label>
            <span role="status">コミット対象 {paths.length} 件</span>
            {eligiblePaths.length > 1 && eligiblePaths.length <= commitFileLimit && <button type="button" className="text-button"
              disabled={gitDisabled} onClick={() => setPaths(paths.length === eligiblePaths.length ? [] : eligiblePaths)}>
              {paths.length === eligiblePaths.length ? '対象の選択を解除' : '対象をすべて選択'}
            </button>}
          </div>
          <textarea id="git-commit-message" rows={2} maxLength={commitMessageLimit} value={message}
            disabled={Boolean(pending)} placeholder="feat: 変更の概要" onChange={event => { setMessage(event.target.value); setMessageSource(undefined) }} />
          {staleMessage && <p className="git-notice git-warning" role="status">コミット対象が変わりました。メッセージを見直すか、AI で文案を作り直してください。</p>}
          <div className="git-commit-actions">
            <button type="button" className="button" aria-describedby="git-ai-transmission" disabled={!canWriteCommit} onClick={proposeMessage}>
              {pending === 'message' ? '文案を生成中…' : 'AI で文案を生成'}
            </button>
            <small id="git-ai-transmission">文案の生成時に、選択したファイルの差分を OpenAI に送信します。</small>
            <button type="submit" className="button primary" disabled={!canWriteCommit || staleMessage || !message.trim()}>
              {pending === 'commit' ? 'コミット中…' : 'ローカルにコミット'}
            </button>
          </div>
        </form>
      </>}
    </div>
    <div className="git-history-container" hidden={view !== 'history'}>
      <GitHistoryView active={active && view === 'history'} version={version} head={status?.head} />
    </div>
  </section>
}
