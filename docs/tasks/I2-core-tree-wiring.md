# I2 Core 邮箱树接线

## 角色

前端实现 Agent。只改前端。

## 依赖

在 I1（壳层与令牌）和 C1（`GET /api/v1/mailbox/tree`）都合入后开始。

## 目标

把 I1 里用旧数据渲染的邮箱树换成真实接口，完成 Core 空间的左栏、中栏、右栏整条路径。

## 上下文

- 结构要求：`docs/design/workspace-ia.md` §4
- C1 返回结构：`docs/tasks/C1-mailbox-tree.md`
- I1 产物：`frontend/src/components/AppRail.vue`、`MailboxTree.vue`、`frontend/src/pages/MailApp.vue`、`frontend/src/router.ts`、`frontend/src/theme.ts`

## 范围

1. 左栏改为调用 `/api/v1/mailbox/tree`，按账号分组渲染；账号节点显示邮箱地址、服务商标记、未读总数；文件夹节点显示名称与未读数。
2. 选择账号或文件夹时更新路由 `/mail/core/:accountId?/:folder?/:itemId?`，并加载对应列表；「全部邮箱」概念不再存在。
3. 中栏列表与右栏详情的选中状态以路由为准，刷新后可恢复。
4. 空状态：没有邮箱时引导去设置连接邮箱；文件夹为空时给出简洁提示。
5. 加载与失败状态：保持结构稳定，不用整页 toast。

## 不在范围

- 后端改动。
- 通知、Agent Mail、Bots。
- 搜索与高级筛选的重新设计；保持现有搜索可用即可。

## 约束

- 未读数以接口返回为准，不在前端自行累加。
- 不新增颜色；沿用 I1 的语义变量。
- 保留 `sanitizeHtml` 与现有 API 客户端。

## 验收

1. `npm run build`、`npm run test` 通过。
2. 两个账号的数据下，树、列表、详情三者数量一致；切换账号与文件夹后 URL 正确。
3. 刷新后恢复到同一账号、文件夹与邮件。
4. 无邮箱时显示引导，不出现空白三栏。

## 回报

改动文件、验收命令与输出、与 C1 接口的字段对应关系、遗留问题。
