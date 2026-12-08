# 通用 HTTP 执行端契约

这是 Singflow 首版适配器支持的请求形态。服务商文档与此不同，需要调整配置或增加专用 Java 适配器。不会把此契约称作 Seedance、Hedra 或其他服务商的官方 API。

## 执行端配置例子

```json
{
  "healthPath": "/health",
  "uploadPath": "/assets",
  "uploadField": "file",
  "uploadResultPointer": "/id",
  "submitPath": "/tasks",
  "statusPath": "/tasks/{id}",
  "taskIdPointer": "/id",
  "statusPointer": "/status",
  "outputPointer": "/output/url",
  "authHeader": "Authorization",
  "authPrefix": "Bearer ",
  "successStatuses": ["completed", "succeeded"],
  "failureStatuses": ["failed", "canceled"],
  "pollIntervalMs": 2000,
  "timeoutSeconds": 1800
}
```

连接地址在执行端的 `baseUrl` 中单独填写。路径从 `/` 开始，拼接到 baseUrl 的已有路径后面。`statusPath` 中的 `{id}` 会替换为经过编码的远程任务 ID。

健康测试仅 GET `healthPath`，没有健康路径时明确显示未配置，不试生成。鉴权密钥取自执行端指定的环境变量。

如果目标服务明确支持幂等头，可再填 `idempotencyHeader`。无论是否配置，平台都不会在受理不明确时自动重复 POST 生成。

## 1. 上传素材

`POST uploadPath`，multipart/form-data，字段名默认 `file`。

响应示例：

```json
{"id":"asset-reference-123"}
```

`uploadResultPointer` 可改为 `/url` 或 `/data/asset_id` 等真实 JSON Pointer。取出的值作为模板中的素材变量。本版对每个素材引用分别上传，尚未实现远端资产跨任务缓存。

这里的 `song` 是选定原曲窗口，48 kHz 双声道 WAV；每个角色 `audio` 是 24 kHz 单声道 WAV，未演唱区间静音。不同角色使用不同文件引用。

## 2. 提交任务

模板例子：

```json
{
  "prompt":"{{prompt}}",
  "duration":"{{duration}}",
  "aspectRatio":"{{aspectRatio}}",
  "image":"{{image}}",
  "video":"{{video}}",
  "masterAudio":"{{song}}",
  "performers":"{{performers}}",
  "scene":"{{scene}}"
}
```

向 `submitPath` POST 编译后的 JSON，请求体完全由模板决定。该例子是待映射的通用字段，不是任意模型都接受的字段。

响应应为 HTTP 2xx，并包含任务 ID，例如：

```json
{"id":"task-123"}
```

HTTP 4xx 作为明确失败；网络超时、HTTP 5xx、无有效任务 ID 等进入「需要对账」。由于目标服务可能已经受理，后续只允许绑定已存在的任务 ID 恢复，不自动重提。

## 3. 查询和产物

`GET /tasks/task-123`，例如：

```json
{"status":"completed","output":{"url":"https://your-file-service.example/output.mp4"}}
```

状态值比较时不区分大小写。未结束状态持续查询；成功状态必须有有效视频 URL。当前下载要求直接返回 HTTP 200，大小不超过 250 MB；URL 应无需额外鉴权，不支持重定向或供应商自定义下载签名流程。需要这些能力时增加专用下载适配器。

`VISUAL` 模板输出画面，平台检查实际时长后合成原歌曲；`FINAL` 输出应已经包含最终声音，平台检查音轨并转为可播放 MP4，不再次混音。两者都需人工确认实际口型。

下载失败后，使用已保存的远程任务 ID 恢复查询。不会重新上传素材、重新 POST 生成或创建新的供应商任务。

## 平台提交方案

创作方先保存项目，然后 `GET /api/projects/{id}/plan`。检查结果中的 `fingerprint` 与 `executable`。提交：

```json
{
  "projectId":"平台项目 ID",
  "idempotencyKey":"每次创作操作的稳定唯一键",
  "planFingerprint":"刚检查的方案指纹"
}
```

`POST /api/jobs`。重复提交同一键和同一方案返回原任务。项目、执行端、模板或技能版本改变后旧指纹将被拒绝；相同幂等键不能悄悄指向另一个方案。

## 合照与表情/场景字段（0.2.0）

角色数组现在还包含 `region`、`regionPixels`、`faceCenter`、`crop`、`expression`、`expressionChange`、`action`。坐标与完整共同图片对应：

```json
{
  "id":"A",
  "image":"角色参考图的上传引用",
  "crop":"从共同图片裁出的身份图引用",
  "region":{"assetId":"平台共同图片 ID","x":0.1,"y":0.15,"width":0.3,"height":0.4},
  "regionPixels":{"x":160,"y":135,"width":480,"height":360,"sourceWidth":1600,"sourceHeight":900},
  "faceCenter":{"x":400,"y":315},
  "expression":"轻微微笑",
  "expressionChange":"轮到演唱时神态投入，唱完放松",
  "action":"轻轻点头"
}
```

这是平台通用契约，目标服务采用不同字段或需要 ROI/mask 时，必须在模板或专用适配器中转换，不假定任意闭源模型都认识这些字段。裁图与全局图片分别上传；同一物理文件的别名在本次任务内复用上传结果。

`scene` 包含 start/change/end/camera/lighting。同样信息会编入完整 prompt；接口支持结构化场景时也可单独传递。项目和模板能力不匹配时，平台不提交生成。
