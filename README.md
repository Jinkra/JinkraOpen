# JinkraOpen

大厅 NPC 显示子服开放状态，右键送服，并会看人。

## 要求

Paper 1.21.11 或 Leaf 1.21.11，Java 22 以上，并装有 [PlaceholderAPI](https://modrinth.com/plugin/placeholderapi) 和 [Citizens](https://citizensnpcs.co)。子服用服务器部署器 [JMSL](https://github.com/Jinkra/JMSL) 管理，放在 `servers/子服名` 里。

## 说明

装在大厅。变量可以写在 NPC 头顶的文字里，把 `子服` 换成子服文件夹的名字：

| 变量 | 显示 |
| --- | --- |
| `%jinkraopen_子服_state%` | “● 现在开放”或“● 暂未开放” |
| `%jinkraopen_子服_time%` | 开放时间，读部署器的 `deploy/schedule.json`，按北京时间 |

选中 NPC 后可以设置：

| 指令 | 作用 |
| --- | --- |
| `/npc metadata set jinkraopen 子服` | 右键就送玩家过去；子服没开机时只提示开放时间 |
| `/npc metadata set jinkrayaw 90` | 看 4 格内最近的人，人走了转回这个方向 |
| `/npc metadata set jinkraitem air` | 手里拿的东西，`air` 是空手 |
| `/npc metadata set jinkrachest elytra` | 胸甲位置穿的东西 |

- 不要再开 Citizens 的 `/npc lookclose`，两个会抢着转头。
- 玩家进大厅时会撤掉上一个子服的材质包。
- 没到开放时间能不能进，由代理插件 [JinkraGate](https://github.com/Jinkra/JinkraGate) 决定。

## 安装

从 [Releases](https://github.com/Jinkra/JinkraOpen/releases) 下载 `JinkraOpen.jar`，放进 `plugins/PlaceholderAPI/expansions`，执行 `/papi register JinkraOpen.jar`，不用重启。

## 编译

需要 JDK 25 以上。把依赖放进 `libs` 文件夹：

- `libraries`：启动过一次的 Paper 或 Leaf 1.21.11 服务端生成的依赖文件夹，整个复制过来
- `PlaceholderAPI-*.jar`

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1 -Jdk "JDK 所在的文件夹"
```

成品是 `dist\JinkraOpen.jar`。

© Made by [Jinkra](https://jinkra.slatt.cn)
