import { useQuery } from '@tanstack/react-query'
import { api, type Provider } from '../api/client'

export function useProviders() {
  const providers = useQuery({ queryKey: ['providers'], queryFn: api.providers, staleTime: 10 * 60_000 })
  const byId = new Map<number, Provider>((providers.data ?? []).map((p) => [p.id, p]))
  return { providers: providers.data ?? [], byId }
}
