import { request } from './editorApi'

export type GitWorkingSource = 'staged' | 'unstaged'
export type GitHistoryScope = 'all' | 'current'

export interface GitChange {
  path: string
  originalPath: string | null
  kind: string
  blockedReason: string | null
}

export interface GitStatus {
  workspaceRoot: string
  branch: string | null
  head: string | null
  commitBlockedReason: string | null
  staged: GitChange[]
  unstaged: GitChange[]
  revision: string
}

export type GitDiffTarget =
  | { source: 'staged'; path: string; revision: string }
  | { source: 'unstaged'; path: string }
  | { source: 'commit'; path: string; commit: string }

export interface GitDiff {
  text: string
  truncated: boolean
}

export interface GitCommitInfo {
  hash: string
  parents: string[]
  refs: string[]
  subject: string
  author: string
  authoredAt: string
}

export interface GitHistory {
  commits: GitCommitInfo[]
  hasMore: boolean
}

export interface GitCommitDetails {
  commit: GitCommitInfo
  message: string
  files: GitChange[]
}

export interface GitSelection {
  paths: string[]
  revision: string
}

const root = '/api/git'
const post = (body: unknown): RequestInit => ({ method: 'POST', body: JSON.stringify(body) })

export const gitApi = {
  status: (signal?: AbortSignal) => request<GitStatus>(root + '/status', { signal }),
  diff: (target: GitDiffTarget, signal?: AbortSignal) => request<GitDiff>(
    root + '/diff?' + new URLSearchParams(target), { signal }),
  history: (scope: GitHistoryScope, limit: number, signal?: AbortSignal) => request<GitHistory>(
    root + '/history?' + new URLSearchParams({ scope, limit: String(limit) }), { signal }),
  details: (hash: string, signal?: AbortSignal) => request<GitCommitDetails>(
    root + '/commits/' + encodeURIComponent(hash), { signal }),
  setStaged: (path: string, staged: boolean) => request<void>(root + '/stage', post({ path, staged })),
  generateMessage: (selection: GitSelection) => request<{ message: string }>(root + '/message', post(selection)),
  commit: (selection: GitSelection, message: string) => request<{ hash: string; subject: string }>(
    root + '/commit', post({ ...selection, message })),
}
