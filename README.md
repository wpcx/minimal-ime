# 极简输入法（MinimalIME）

原创 Android 输入法，只有中文拼音（26 键全拼）、英文、数字、标点和特殊符号。
为安卓大屏设备而做：按键大、布局简单，点按稳、看得清。

- 无 emoji、无剪贴板、无常用语、无账号、无统计
- 无任何可点击链接：键盘、设置页、关于页均无网址/邮箱/反馈/商店入口
- 无弹窗：无广告、无提示、无更新弹窗
- 完全离线：不申请 INTERNET 权限，词库打包在 APK 内
- 深浅色跟随系统（也可手动选），按键震动可关，候选词默认 15 个、个数可在设置里任意填写
- 候选栏右端有向下小箭头手动收起，全面屏边框手势由系统处理（先收键盘，再返回应用）

## 适用范围

适合**户外安卓大屏、平板、嵌入式安卓大屏和大尺寸手机**等大屏设备：
键盘按键大、布局简单，在大屏上点按更稳、更易看清，户外强光下也不容易误触。

在这类设备上，它的优势是：**0 联网**（完全离线，不申请联网权限）、
**无配置**（装好启用即可打字，不用调一堆设置）、**无广告、无弹窗、
无链接、无跳转**（不会跳浏览器或其他应用），适合长期固定用途的设备，
不用担心联网泄露、广告干扰或误点跳出。

小屏幕手机会自动切换紧凑行高（整体约 278dp），大屏保持大按键行高。

## 更新

- v1.10.0：小屏紧凑布局适配；修复双手快速连打时多指吞键；词库按拼音重排，修复部分拼音出词异常。
- v1.9.9：点聊天发送按钮不收键盘；顶部关闭按钮区域放行。

## 截图

| 中文键盘 | 英文键盘 |
| --- | --- |
| <img src="docs/screenshots/screenshot-zh.png" width="360"> | <img src="docs/screenshots/screenshot-en.png" width="360"> |
| 符号键盘 | 数字键盘 |
| <img src="docs/screenshots/screenshot-symbols.png" width="360"> | <img src="docs/screenshots/screenshot-numbers.png" width="360"> |

## 词库

中文词库来自开源项目雾凇拼音（rime-ice）的 `cn_dicts/base.dict.yaml`
与 `cn_dicts/8105.dict.yaml`，按 GPL-3.0 使用（许可见
`dict-src/LICENSE-rime-ice`）。转换脚本见 `tools/convert_dict.py`，
产物为 `app/src/main/assets/dict.txt`（443,675 条，含生僻字读音）。
应用内「关于」页有纯文本许可说明。

两个大文件因上传大小限制以 gzip+base64 分片形式存放在仓库里，
构建/转换时会自动还原，无需手动处理：

- `dict-data/dict.txt.gz.b64.part1`、`part2` → `app/src/main/assets/dict.txt`
  （`build.sh` 自动拼装）
- `dict-src/base.dict.yaml.gz.b64.part1`～`part3` → `dict-src/base.dict.yaml`
  （`tools/convert_dict.py` 自动还原）

手动还原示例：

    cat dict-data/dict.txt.gz.b64.part1 dict-data/dict.txt.gz.b64.part2 \
      | base64 -d | gzip -d > app/src/main/assets/dict.txt

候选引擎支持：精确匹配、前缀匹配、简拼（首字母）、连续拼音整句
切分（动态规划），并按词频排序；选过的词会在本机学习加权。

## 构建

纯 Java，无第三方依赖，用 Android SDK 工具链手动构建。
需要 Android SDK（build-tools 36.0.0、platform android-36）：

    export ANDROID_HOME=/path/to/android-sdk
    export KEYSTORE_PASS='your-own-keystore-password'
    bash build.sh

产物：`minimal-ime-26key.apk`
包名 `org.minimalime.keyboard`，minSdk 26，targetSdk 35。
签名密钥 `keystore.jks` 首次构建时在本机自签名生成，不随源码分发；
升级安装需用同一密钥，请自行妥善保管，不要提交到仓库。

## 已知不足

- 无模糊音、无拼音纠错、无双拼/九宫格/手写/语音
- 英文无联想词典
- 首次安装请按设置页引导启用

## 许可证

本项目以 GNU General Public License v3.0 发布，见 `LICENSE`。
中文词库来自雾凇拼音（rime-ice），同为 GPL-3.0，见
`dict-src/LICENSE-rime-ice`。
