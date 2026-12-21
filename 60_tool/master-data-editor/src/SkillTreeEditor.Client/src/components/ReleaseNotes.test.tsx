import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import * as editor from '../api/editorApi'
import { toolJobApi } from '../api/toolJobApi'
import { ReleaseNotes } from './ReleaseNotes'

afterEach(() => vi.restoreAllMocks())

it('保存・プレビュー・公開確認を分け、初期状態では通知を送らない', async () => {
  const item = { kind: 'Api' as const, releaseId: 'a'.repeat(64), commit: '123abcd', createdAtUtc: '2026-01-01T00:00:00Z',
    confirmedAtUtc: '2026-01-02T00:00:00Z', deployedAtUtc: '2026-01-03T00:00:00Z' }
  vi.spyOn(toolJobApi, 'releases').mockResolvedValue([item])
  const note = { fileName: '2026-01-01-v0.1.0.md', revision: '123', published: false, draft: true, notifyDiscord: false,
    text: { version: '0.1.0', slug: 'test', title: 'お知らせ', summary: '概要文', body: '冒険の記録',
      publishedAt: '2026-01-01T00:00:00+09:00', releases: [{ kind: item.kind, releaseId: item.releaseId }] } }
  const api = vi.spyOn(editor, 'request')
    .mockResolvedValueOnce([note])
    .mockResolvedValueOnce({ ...note, revision: 'saved' })
    .mockResolvedValueOnce({ html: '<p>冒険の記録</p>', releaseUrl: '/releases/test' })
    .mockResolvedValueOnce({ ...note, published: true, draft: false })
  const dirty = vi.fn()
  render(<ReleaseNotes active onDirtyChange={dirty} />)
  fireEvent.change(await screen.findByLabelText('タイトル'), { target: { value: '修正版' } })
  expect(dirty).toHaveBeenLastCalledWith(true)
  expect(screen.getByRole('button', { name: '公開を確認' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: '下書き保存' }))
  await screen.findByText(/下書きを保存しました/)
  expect(dirty).toHaveBeenLastCalledWith(false)
  fireEvent.click(screen.getByRole('button', { name: 'プレビュー' }))
  await screen.findByText('/releases/test')
  expect(screen.getByRole('checkbox')).not.toBeChecked()
  fireEvent.click(screen.getByRole('button', { name: '公開を確認' }))
  expect(api).toHaveBeenCalledTimes(3)
  fireEvent.click(await screen.findByRole('button', { name: 'Web に公開' }))
  await waitFor(() => expect(api).toHaveBeenCalledTimes(4))
  expect(JSON.parse(String(api.mock.calls[3][1]?.body))).toEqual({
    confirmed: true, discordSlug: null, notifyDiscord: false, revision: 'saved', fileName: note.fileName,
  })
})
