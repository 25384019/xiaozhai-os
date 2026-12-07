# 主控 E2E 业务闭环验证报告

> 执行时间：2026-12-07 · 执行者：Coordinator（主控）
> 环境：后端 127.0.0.1:8080（Spring Boot 3.3.5 / Mock Provider）· MySQL 127.0.0.1:3307 · 前端 127.0.0.1:5173

## 结论速览

| 用例 | 内容 | 结果 |
|---|---|---|
| E2E-1 | 注册 / 重复注册 409 / 登录 / 默认授权 6 条 | PASS |
| E2E-2 | 审批被拒 → 任务 FAILED 且零写入 | PASS |
| E2E-3 | 任务取消 → CANCELLED | PASS |
| E2E-4 | 服务重启后任务持久化 + 批准续跑 → SUCCEEDED + verified | PASS |
| E2E-5 | 音乐上传/Range 206/越权 404/队列乐观锁 409 | PASS |

## 关键证据

```
## _e2e1.txt
[E2E-1 注册] status=201 userId=usr_73f0653609234a4395141970a661227a role=USER
[E2E-1 重复注册] status=409 (期望409)
[E2E-1 登录] status=200 token=ok
[E2E-1 默认授权] 200 count=6

## _e2e2.txt
[E2E-2 建任务] 201 tsk_caf75f01b5cd48e4a97dc4d537385d90
[E2E-2 拒绝审批] 200 -> REJECTED
[E2E-2 终态] FAILED  (期望 FAILED/PARTIAL/CANCELLED，不应 SUCCEEDED)
[E2E-2 无写入校验] 文档数 before=0 after=0  (期望相等)

## _e2e3.txt
[E2E-3 建任务] 201 tsk_fb4eb0e31c2242f2a04c269fa95f0134
[E2E-3 取消] 200 -> status=CANCELLED
[E2E-3 终态] CANCELLED (期望 CANCELLED)

## _e2e4a.txt
[重启前] 建任务 201 tsk_cf6bb9c78ddd4b7cb24572770cdba7e5
[重启前] status=RUNNING sub=WAITING_APPROVAL approval=apr_29edb314f6194aec8a40084bb3e8b4e8

## _e2e4b.txt
[重启后] 任务仍在? 200 status=RUNNING sub=WAITING_APPROVAL planVersion=1
[重启后] steps=[(1, 'WAITING_APPROVAL')]
[重启后 批准] 200 -> APPROVED
[重启后 终态] SUCCEEDED
[重启后 产物] [{"kbId": "kbb_alice_default", "kind": "kb_document", "docId": "doc_acae8cee1fd04bea9fefe9c0f38df21a", "title": "Mock Agent 自动生成笔记", "version": 1, "verified": true, "revisionId": "rev_78e6946c39264faf8085cee51d6968ac"}]

## _e2e5.txt
[音乐上传文件] 201 fileId=fil_0c04741879014419aa49542ac3bde782 detectedMime=audio/wav
[音乐入库] 201 trackId=trk_c0c3cf46055344889762d400a3670344 mime=audio/wav
[Range 流] status=206 Content-Range=bytes 0-99/32044 Accept-Ranges=bytes 读到 100 字节
[音频越权] 404 (期望404)
[队列保存] 200 ver=1
[队列旧版本冲突] 200 (期望409)
[队列读回] pos=20.0 tracks=['trk_c0c3cf46055344889762d400a3670344']

## _e2e5b.txt
[初始] ver=1 (不存在时默认1)
[第1次PUT] 200 ver=1
[第2次PUT 正确版本1] 200 ver=2
[第3次PUT 用过期版本1] 409 (期望409) -> {"code":"VERSION_CONFLICT","message":"版本冲突，请刷新最新内容后重试","traceId":"trc_e097dc91d30542238258b952","retryable":false}
[最终] ver=2 pos=2.0 (若第3次被拒，pos应=2)

```

## 说明

- E2E-5 首次测试误把「创建队列」当成「更新」，导致误判乐观锁失效；复测（先成功更新到 v2，再用 v1 提交）确认 **409 正确拒绝**，数据未被污染。
- 重启恢复用例：后端进程被真实 kill 后重启，任务 WAITING_APPROVAL 状态从 DB 恢复，批准后调度器接续执行并完成 KbPort.readDocument 重读核验。
