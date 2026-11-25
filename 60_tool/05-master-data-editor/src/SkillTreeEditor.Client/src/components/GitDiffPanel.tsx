import { useCallback, useMemo } from 'react'
import { gitApi, type GitDiffTarget } from '../api/gitApi'
import { useGitQuery } from './useGitQuery'

function diffLines(text: string) {
  let before: number | undefined
  let after: number | undefined
  const lines = text.split(/\r?\n/)
  if (lines.at(-1) === '') lines.pop()
  return lines.map(line => {
    if (line.startsWith('diff --git ')) {
      before = undefined
      after = undefined
    }
    const hunk = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/.exec(line)
    if (hunk) {
      before = Number(hunk[1])
      after = Number(hunk[2])
      return { line, kind: 'hunk' }
    }
    if (before !== undefined && after !== undefined) {
      if (line.startsWith('+')) return { line, kind: 'added', after: after++ }
      if (line.startsWith('-')) return { line, kind: 'deleted', before: before++ }
      if (line.startsWith(' ')) return { line, kind: 'context', before: before++, after: after++ }
    }
    return { line, kind: 'meta' }
  })
}

const sourceLabel = { staged: 'ステージ済み', unstaged: '未ステージ', commit: 'コミット' }

export function GitDiffPanel({ target, version, active }: { target?: GitDiffTarget; version: number; active: boolean }) {
  const source = target?.source
  const path = target?.path
  const hash = target?.source === 'commit' ? target.commit : undefined
  const revision = target?.source === 'staged' ? target.revision : undefined
  const load = useCallback(async (signal: AbortSignal) => {
    if (path && source === 'staged' && revision) return gitApi.diff({ source, path, revision }, signal)
    if (path && source === 'unstaged') return gitApi.diff({ source, path }, signal)
    if (path && source === 'commit' && hash) return gitApi.diff({ source, path, commit: hash }, signal)
    throw new Error('差分を表示するファイルを選択してください。')
  }, [source, path, hash, revision])
  const { value, loading, error } = useGitQuery(load, version, active && Boolean(path))
  const lines = useMemo(() => value?.text ? diffLines(value.text) : [], [value?.text])
  return <section className="git-diff-panel" aria-label="ファイルの差分">
    <header className="git-pane-heading git-diff-heading">
      <h2>差分</h2>
      {source && <span>{sourceLabel[source]}</span>}
      {path && <code title={path}>{path}</code>}
    </header>
    {!target && <p className="git-empty">ファイルを選択すると差分を表示します。</p>}
    {loading && <p className="git-empty" role="status">差分を読み込んでいます…</p>}
    {error && <p className="git-notice git-error" role="alert">{error}</p>}
    {value && (value.text ? <pre className="git-diff-code" aria-label="差分の内容" tabIndex={0}><code>
      {lines.map(({ line, kind, before, after }, index) => <span key={index} className={'git-diff-line ' + kind}>
        <span className="git-diff-number" aria-hidden="true">{before}</span>
        <span className="git-diff-number" aria-hidden="true">{after}</span>
        <span>{line}{'\n'}</span>
      </span>)}
    </code></pre> : <p className="git-empty">表示できるテキスト差分はありません。</p>)}
    {value?.truncated && <p className="git-notice">差分の表示上限に達しました。</p>}
  </section>
}
