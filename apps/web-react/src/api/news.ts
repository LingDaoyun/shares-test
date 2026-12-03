import axios from 'axios'
import { API_BASE_URL } from './base'
import type { FinancialNewsSnapshot, NewsAnalysis } from '../types/news'

export function fetchFinancialNews() {
  return axios.get<FinancialNewsSnapshot>(`${API_BASE_URL}/news/current`, { timeout: 30000 }).then(response => response.data)
}

export function refreshFinancialNews() {
  return axios.post<FinancialNewsSnapshot>(`${API_BASE_URL}/news/refresh`, undefined, { timeout: 30000 }).then(response => response.data)
}

export function analyzeFinancialNews(id: string) {
  return axios.post<NewsAnalysis>(`${API_BASE_URL}/news/${encodeURIComponent(id)}/analysis`, undefined, { timeout: 360000 }).then(response => response.data)
}
