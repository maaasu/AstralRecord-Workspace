import { useEffect, useState } from 'react'

export interface GitQuery<T> {
  value?: T
  error?: string
  loading: boolean
}

export function gitErrorMessage(reason: unknown) {
  return reason instanceof Error ? reason.message : String(reason)
}

export function useGitQuery<T>(load: (signal: AbortSignal) => Promise<T>, version: number, enabled: boolean): GitQuery<T> {
  const [result, setResult] = useState<GitQuery<T> & { load: typeof load; version: number }>()
  useEffect(() => {
    if (!enabled) {
      setResult(undefined)
      return
    }
    const controller = new AbortController()
    void load(controller.signal).then(value => {
      if (!controller.signal.aborted) setResult({ value, load, version, loading: false })
    }, reason => {
      if (!controller.signal.aborted) setResult({ error: gitErrorMessage(reason), load, version, loading: false })
    })
    return () => controller.abort()
  }, [load, version, enabled])
  return enabled && result?.load === load && result.version === version ? result : { loading: enabled }
}
