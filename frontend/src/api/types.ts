// ============================================================================
// XiaoZhaiOS P0 Frontend API Type Definitions
// Strictly aligned with V1.1 03-openapi-draft.yaml schemas
// ============================================================================

export interface ErrorResponse {
  code: string
  message: string
  traceId: string
  retryable: boolean
  retryAfterSeconds?: number | null
  userAction?: string | null
  details?: Record<string, unknown> | null
}

export interface CursorPage<T> {
  items: T[]
  nextCursor?: string | null
  hasMore: boolean
  total?: number | null
}

export interface UserProfile {
  userId: string
  username: string
  role: 'USER' | 'ADMIN'
  timezone?: string
  quotaBytes?: number
  enabledApps?: string[]
}

export interface LoginRequest {
  username: string
  password: string
  deviceLabel?: string
}

export interface LoginResponse {
  accessToken: string
  expiresAt: string
  user: UserProfile
}

export interface RegisterRequest {
  username: string
  password: string
  timezone?: string
}

export type ActionScope = 'READ' | 'WRITE' | 'DELETE' | 'EXTERNAL_SEND'
export type GrantStatus = 'PENDING' | 'ACTIVE' | 'REVOKED' | 'EXPIRED'

export interface AuthGrant {
  grantId: string
  resourceDomain: string
  resourceScopeRef?: string
  actionScope: ActionScope
  destination?: string | null
  grantVersion: number
  status: GrantStatus
}

export interface CreateGrantRequest {
  granteeType: 'AGENT' | 'TASK' | 'MCP'
  resourceDomain: string
  resourceScopeRef?: string
  actionScope: ActionScope
  destination?: string | null
  expiresAt?: string | null
}

export type ApprovalStatus =
  | 'PENDING'
  | 'APPROVED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CONSUMED'
  | 'INVALIDATED'

export interface ApprovalTicket {
  approvalId: string
  actionType: string
  targetId: string
  targetVersion?: number | null
  destination?: string | null
  canonicalParamsHash: string
  impactSummary?: string
  status: ApprovalStatus
  expiresAt: string
}

export interface WorkspaceApp {
  appKey: string
  displayName: string
  enabled: boolean
}

export interface WorkspaceNotification {
  notificationId: string
  sourceType: string
  sourceId?: string | null
  title: string
  summary: string
  isRead: boolean
  createdAt: string
}

export type FileStatus = 'STAGING' | 'ACTIVE' | 'RECYCLED' | 'PURGING' | 'PURGED'

export interface FileObject {
  fileId: string
  workspaceId: string
  displayName: string
  mimeType?: string
  sizeBytes: number
  sha256: string
  status: FileStatus
}

export interface KbBase {
  kbId: string
  name: string
  description?: string | null
  status: 'ACTIVE' | 'ARCHIVED' | 'DELETED'
}

export interface KbFolder {
  folderId: string
  kbId: string
  parentId?: string | null
  name: string
}

export interface KbDocument {
  docId: string
  kbId: string
  title: string
  currentRevisionId: string
  version: number
  status: 'ACTIVE' | 'ARCHIVED' | 'DELETED'
  folderId?: string | null
  contentMarkdown?: string
  sourceFileId?: string | null
}

export interface CitationSnippet {
  docId: string
  revisionId: string
  headingPath?: string
  charStart: number
  charEnd: number
  excerpt: string
}

export interface KbSearchResponse {
  indexStatus: 'HEALTHY' | 'DEGRADED' | 'REBUILDING'
  items: CitationSnippet[]
}

export type ProviderStatus =
  | 'UNVERIFIED'
  | 'AVAILABLE'
  | 'AUTH_FAILED'
  | 'RATE_LIMITED'
  | 'DISABLED'

export interface ProviderConfigView {
  providerId: string
  name: string
  baseUrl: string
  maskedKey: string
  defaultModel: string
  isMock?: boolean
  status: ProviderStatus
}

export interface ProviderProbeResult {
  status: 'AVAILABLE' | 'AUTH_FAILED' | 'RATE_LIMITED' | 'TIMEOUT' | 'ERROR'
  latencyMs: number
  capabilities: {
    streaming: 'VERIFIED' | 'UNKNOWN' | 'UNSUPPORTED'
    tools: 'VERIFIED' | 'UNKNOWN' | 'UNSUPPORTED'
    vision: 'VERIFIED' | 'UNKNOWN' | 'UNSUPPORTED'
  }
}

export interface ChatSession {
  sessionId: string
  title: string
  mode: 'QA' | 'AGENT'
  activeProviderId?: string | null
  activeModel?: string | null
  boundKbIds: string[]
  // 后端会话响应含 createdAt/updatedAt（契约修订 #1）；updatedAt 用于列表排序与展示
  createdAt?: string
  updatedAt: string
}

export interface ChatMessage {
  messageId: string
  role: 'USER' | 'ASSISTANT' | 'SYSTEM_SUMMARY'
  contentText: string
  status: 'STREAMING' | 'COMPLETED' | 'INTERRUPTED' | 'CANCELLED' | 'FAILED'
  modelSnapshot?: Record<string, unknown>
  citations?: CitationSnippet[]
  memoryRefs?: string[]
  lastSeq?: number
  // AC-CHAT-004：AGENT 模式下由后端回填的后台任务 ID（QA 模式为 null/undefined）
  taskRunId?: string | null
}

export interface SendMessageResponse {
  messageId: string
  taskRunId?: string | null
  streamUrl: string
}

export type TaskRunStatus =
  | 'QUEUED'
  | 'RUNNING'
  | 'SUCCEEDED'
  | 'PARTIAL'
  | 'FAILED'
  | 'PENDING_RECONCILE'
  | 'CANCELLED'

export interface TaskRunStep {
  stepId: string
  stepNo?: number
  status: string
  toolKey?: string
  summary?: string
}

export interface TaskRunView {
  taskRunId: string
  status: TaskRunStatus
  subStatus?: string | null
  artifacts?: Record<string, unknown>[]
  createdAt: string
  planVersion?: number
  steps?: TaskRunStep[]
  latestSeq?: number
  notificationPending?: boolean
  errorCode?: string
}

export interface TaskManualTodo {
  todoId: string
  title: string
  dueAt?: string | null
  status: 'OPEN' | 'DONE' | 'ARCHIVED'
  reminderAt?: string | null
}

export type MemoryStatus =
  | 'CANDIDATE'
  | 'CONFIRMED'
  | 'REJECTED'
  | 'CONFLICT_PENDING'
  | 'EXPIRED'
  | 'REVOKED'
  | 'SUPERSEDED'

export interface MemoryEntry {
  memoryId: string
  category: 'PREFERENCE' | 'GOAL' | 'PROJECT' | 'FACT' | 'HEALTH' | 'FINANCE'
  topicKey: string
  scope: string
  contentText: string
  status: MemoryStatus
  allowExternalSend?: boolean
  version: number
  sourceType?: string
  sourceRefId?: string
  validFrom?: string
  validTo?: string
  statementType?: 'USER_EXPLICIT' | 'MODEL_INFERRED' | 'UNCONFIRMED_GUESS'
}

export interface ToolCatalogItem {
  toolKey: string
  toolVersion: string
  ownerAppKey: string
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH'
  idempotentMode: string
  enabled: boolean
  version: number
}

export interface MusicTrack {
  trackId: string
  fileId: string
  title: string
  artist?: string | null
  album?: string | null
  coverFileId?: string | null
  durationSec?: number | null
  mimeType: string
  status: 'ACTIVE' | 'MISSING_FILE' | 'DELETED'
}

export interface MusicQueueState {
  deviceId: string
  trackIds: string[]
  currentIndex: number
  positionSec: number
  playMode?: 'SEQUENCE' | 'LOOP' | 'SINGLE'
  volume?: number
  version: number
}

export interface TimerSession {
  timerId: string
  status: 'RUNNING' | 'PAUSED' | 'COMPLETED' | 'CANCELLED'
  endAtUtc?: string | null
  remainingSec?: number
}

export interface AuditEventItem {
  eventId: string
  traceId: string
  taskRunId?: string
  stepId?: string
  action: string
  decision: string
  reasonCode?: string
  createdAt: string
}

export interface SseEventMessage {
  id?: string
  event: string
  data: string
}
