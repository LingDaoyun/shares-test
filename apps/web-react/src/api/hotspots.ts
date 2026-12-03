import axios from 'axios'
import { API_BASE_URL } from './base'
import type { HotspotSnapshot } from '../types/hotspot'

export function fetchHotspotSnapshot() {
  return axios.get<HotspotSnapshot>(`${API_BASE_URL}/hotspots/current`, { timeout: 30000 }).then(response => response.data)
}

export function refreshHotspots() {
  return axios.post<HotspotSnapshot>(`${API_BASE_URL}/hotspots/refresh`, undefined, { timeout: 30000 }).then(response => response.data)
}
