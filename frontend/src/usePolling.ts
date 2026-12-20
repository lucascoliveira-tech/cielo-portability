import { useEffect, useRef } from 'react'

/**
 * Calls `callback` every `intervalMs` while `active`. The next call is scheduled only after the previous one
 * finishes, so requests never overlap; polling stops as soon as `active` turns false or the component unmounts.
 */
export function usePolling(callback: () => Promise<unknown>, active: boolean, intervalMs: number) {
  const latest = useRef(callback)

  useEffect(() => {
    latest.current = callback
  }, [callback])

  useEffect(() => {
    if (!active) {
      return undefined
    }
    let cancelled = false
    let timer: ReturnType<typeof setTimeout>
    const tick = async () => {
      try {
        await latest.current()
      } finally {
        if (!cancelled) {
          timer = setTimeout(tick, intervalMs)
        }
      }
    }
    timer = setTimeout(tick, intervalMs)
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [active, intervalMs])
}
