"""Simplified Chinese (zh_CN) language pack configuration.

Consumed by tools/build_pack.py. Other languages can use tools/packs/template.py
as a starting point and add their own column to tools/translations.csv.
"""
from __future__ import annotations

import re

LOCALE = "zh_CN"
NAME = "简体中文"
VERSION = "0.2.0"
DESCRIPTION = "Simplified Chinese language pack for Ghidra"
SCRIPT = "han"
ROW_TYPE_FORMAT = "{0}（行类型：{1}）"
ROW_TYPE_ONLY_FORMAT = "（行类型：{0}）"

PATTERNS = [
    # file / project operations
    (r"Could not copy folder (.+)", "无法复制文件夹：{0}"),
    (r"Could not copy file (.+)", "无法复制文件：{0}"),
    (r"Failed to copy/move (.+)", "复制/移动失败：{0}"),
    (r"Failed to get checkout information for (.+)", "获取检出信息失败：{0}"),
    (r"Failed to launch tool for: (.+)", "启动工具失败：{0}"),
    (r"Failed to launch (.+)", "启动失败：{0}"),
    (r"Could not find file in project: (.+)", "在项目中找不到文件：{0}"),
    (r"Could not open project for update: (.+)", "无法打开项目进行更新：{0}"),
    (r"Could not open project (.+)", "无法打开项目：{0}"),
    (r"Error creating default workspace: (.+)", "创建默认工作区出错：{0}"),
    (r"Project already exists at: (.+)", "项目已存在于：{0}"),
    (r"No checkouts exist for (.+)", "不存在检出：{0}"),
    (r"Error saving project: (.+)", "保存项目出错：{0}"),
    (r"Error saving data: (.+)", "保存数据出错：{0}"),
    (r"Error loading default tool: (.+)", "加载默认工具出错：{0}"),
    (r"Error in xml in saved property (.+)", "已保存属性中的 XML 错误：{0}"),
    # analysis / program
    (r"Could not find memory associated with (.+)", "找不到关联的内存：{0}"),
    (r"Failed to create Structure variable (.+)", "创建结构体变量失败：{0}"),
    (r"Could not find structure datatype (.+)", "找不到结构体数据类型：{0}"),
    (r"Error exporting to C: (.+)", "导出为 C 出错：{0}"),
    (r"Error saving script: (.+)", "保存脚本出错：{0}"),
    (r"Failed to save image: (.+)", "保存图像失败：{0}"),
    (r"Error creating archive file \((.+)", "创建归档文件出错（{0}"),
    (r"Archive file not found: (.+)", "找不到归档文件：{0}"),
    (r"Unable to obtain lock for archive: (.+)", "无法获取归档锁：{0}"),
    (r"Cannot save archive to (.+)", "无法将归档保存到：{0}"),
    (r"Could not delete file (.+)", "无法删除文件：{0}"),
    (r"No data types found to (.+)", "未找到可处理的数据类型：{0}"),
    (r"Name already exists: (.+)", "名称已存在：{0}"),
    # symbol / label / code
    (r'Unable to create the symbol "(.+)"', '无法创建符号 "{0}"'),
    (r"No field named \"(.+)\"", '没有名为 "{0}" 的字段'),
    (r"Invalid Memory Block Name: (.+)", "无效的内存块名称：{0}"),
    (r"Invalid stack offset: (.+)", "无效栈偏移：{0}"),
    (r"Register does not exist: (.+)", "寄存器不存在：{0}"),
    (r"Could not find importer service\.?", "找不到导入器服务。"),
    # search / strings
    (r'No search results found for "(.+)"', '未找到搜索结果："{0}"'),
    (r"Search Limit Exceeded!.*", "超出搜索限制！"),
    (r"Missing Help - (.+)", "缺少帮助 - {0}"),
    (r"Invalid URL annotation: (.+)", "无效 URL 注解：{0}"),
    (r"Unsupported Ghidra URL annotation: (.+)", "不支持的 Ghidra URL 注解：{0}"),
    (r"Invalid Ghidra URL: (.+)", "无效的 Ghidra URL：{0}"),
    (r"Unsupported paste link condition: (.+)", "不支持的粘贴链接条件：{0}"),
    (r"Unrecognized indicator \((.+)", "无法识别的指示符（{0}"),
    (r"Data-type has unknown length: (.+)", "数据类型长度未知：{0}"),
    (r"No path transformation applies to (.+)", "没有路径转换适用于：{0}"),
    # generic "Title: detail" fallbacks for common prefixes already translated
    (r"Error Creating Default Workspace: (.+)", "创建默认工作区出错：{0}"),
    (r"Error Creating Input Stream", "创建输入流出错"),
    (r"Failed to read the url from (.+)", "无法读取 URL：{0}"),
    # navigation tooltips / task titles / error messages
    # toolbar tooltips may have the key binding appended: "... (shift-click inverts direction) (Ctrl+Shift+D)"
    (r"^Go To Next Bookmark: (.+?) \(shift-click inverts direction\)(.*)$", "转到下一个书签：{0}（Shift 单击反转方向）{1}"),
    (r"^Go To Previous Bookmark: (.+?) \(shift-click inverts direction\)(.*)$", "转到上一个书签：{0}（Shift 单击反转方向）{1}"),
    (r"^Go To Next Non-Bookmark: (.+?) \(shift-click inverts direction\)(.*)$", "转到下一个非书签：{0}（Shift 单击反转方向）{1}"),
    (r"^Go To Previous Non-Bookmark: (.+?) \(shift-click inverts direction\)(.*)$", "转到上一个非书签：{0}（Shift 单击反转方向）{1}"),
    # dynamic borders / program menu items
    (r"^Active Project: (.*)$", "活动项目：{0}"),
    (r"^Close '(.+)'$", "关闭“{0}”"),
    (r"^Save '(.+)' As\.\.\.$", "将“{0}”另存为..."),
    (r"^Save '(.+)' As$", "将“{0}”另存为"),
    (r"^Save '(.+)'$", "保存“{0}”"),
    (r"^Options for '(.+)'$", "“{0}”选项"),
    # symbol tree / data type manager dynamic tree text and tooltips
    (r"^(\d+) more\.\.\.$", "还有 {0} 个..."),
    (r'^There are (\d+) nodes named "(.+)" not being shown$', '有 {0} 个名为“{1}”的节点未显示'),
    (r'^Contains labels that start with "(.+)" \((\d+)\)$', '包含以“{0}”开头的标签（{1}）'),
]

# Navigation type names used in Next/Previous actions and tooltips.
_NAV_TYPES = {
    "Data": "数据",
    "Instruction": "指令",
    "Undefined": "未定义项",
    "Function": "函数",
    "Label": "标签",
    "Same Bytes Value": "相同字节值",
    "Instruction Not In a Function": "不在函数中的指令",
    "Non-Data": "非数据",
    "Non-Instruction": "非指令",
    "Non-Undefined": "非未定义项",
    "Non-Label": "非标签",
    "Different Bytes Value": "不同字节值",
}
for _en, _zh in _NAV_TYPES.items():
    _esc = re.escape(_en)
    PATTERNS.append((r"^Go To Next " + _esc + r" \(shift-click inverts direction\)(.*)$",
        f"转到下一个{_zh}（Shift 单击反转方向）{{0}}"))
    PATTERNS.append((r"^Go To Previous " + _esc + r" \(shift-click inverts direction\)(.*)$",
        f"转到上一个{_zh}（Shift 单击反转方向）{{0}}"))
    PATTERNS.append((r'^Unable to locate another "' + _esc +
        r'" past the current range, in the current direction\.$',
        f"在当前方向上，当前范围之外找不到另一个“{_zh}”。"))

# Bookmark tooltips with concrete state names (translate the state name too).
_BOOKMARK_STATES = {
    "All Types": "所有类型",
    "Analysis": "分析",
    "Error": "错误",
    "Info": "信息",
    "Note": "注释",
    "Warning": "警告",
    "Custom": "自定义",
}
for _dir_en, _dir_zh in (("Next", "下一个"), ("Previous", "上一个")):
    for _kind_en, _kind_zh in (("Bookmark", "书签"), ("Non-Bookmark", "非书签")):
        for _state_en, _state_zh in _BOOKMARK_STATES.items():
            PATTERNS.append((
                r"^Go To " + _dir_en + " " + re.escape(_kind_en) + ": " +
                re.escape(_state_en) + r" \(shift-click inverts direction\)(.*)$",
                f"转到{_dir_zh}{_kind_zh}：{_state_zh}（Shift 单击反转方向）{{0}}"))

# Window menu / component titles and dynamic titles.
PATTERNS.extend([
    (r"^CodeBrowser(\([^)]*\))?:\s*(.*)$", "代码浏览器{0}：{1}"),
    (r"^CodeBrowser(\([^)]*\))?$", "代码浏览器{0}"),
    (r"^\[Listing: (.+)\]$", "[代码列表：{0}]"),
    (r"^\[Decompile: (.+)\]$", "[反编译：{0}]"),
    (r"^Listing: (.+?) - \((\d+) addresses selected\)$", "代码列表：{0} - （已选择 {1} 个地址）"),
    (r"^Listing: (.+?) - \(1 address selected\)$", "代码列表：{0} - （已选择 1 个地址）"),
    (r"^Listing: (.+?) - \((.+)\)$", "代码列表：{0} - （{1}）"),
    (r"^Listing: (.+)$", "代码列表：{0}"),
    (r"^Decompile: (.+?) -\s+\((.+)\)$", "反编译：{0}（{1}）"),
    (r"^Decompile: (.+)$", "反编译：{0}"),
    (r"^Bytes: (.+)$", "字节：{0}"),
    (r"^About: (.+)$", "关于：{0}"),
    (r"^About (.+)$", "关于 {0}"),
    (r"^(\d+) addresses selected$", "已选择 {0} 个地址"),
    (r"^Create Selection from (.+)$", "从 {0} 创建选择"),
    (r"^Create selection from marked location: (.+)$", "从标记位置创建选择：{0}"),
    (r"^Selected Ranges in (.+)$", "{0} 中的所选范围"),
    (r"^Scope Flow Selection: Selecting (\d+) addresses$", "作用域流选择：正在选择 {0} 个地址"),
    (r"^Selection Table (.+)$", "选择表：{0}"),
    (r"^Auto Analyze '(.+)'\.\.\.$", "自动分析“{0}”..."),
    (r"^Validate (.+)$", "验证 {0}"),
    # dynamic dialog / task window titles
    (r"^Add Label at (.+)$", "在 {0} 添加标签"),
    (r"^Edit Label at (.+)$", "在 {0} 编辑标签"),
    (r"^Rename Parameter: (.+)$", "重命名参数：{0}"),
    (r"^Rename Local Variable: (.+)$", "重命名局部变量：{0}"),
    (r"^Set Parameter Comment: (.+)$", "设置参数注释：{0}"),
    (r"^Set Local Variable Comment: (.+)$", "设置局部变量注释：{0}"),
    (r"^Set Comment\(s\) at Address (.+)$", "在地址 {0} 设置注释"),
    (r"^Set Key Binding for (.+)$", "设置 {0} 的键绑定"),
    (r"^Configure Theme: (.+)$", "配置主题：{0}"),
    (r"^Edit (.+) Bitfield$", "编辑 {0} 位域"),
    (r"^Edit Field Name: (.+)$", "编辑字段名称：{0}"),
    (r"^Edit (.+): (.+)$", "编辑 {0}：{1}"),
    (r"^Popup Window Showing All (.+) Tabs$", "显示所有 {0} 标签页的弹出窗口"),
    (r"^Relevant Actions \((\d+)\)$", "相关操作（{0}）"),
    (r"^All Valid Local and Global Actions \((\d+)\)$", "所有有效的本地和全局操作（{0}）"),
    (r"^All Local and Global Actions \((\d+)\)$", "所有本地和全局操作（{0}）"),
    (r"^Version History for (.+)$", "{0} 的版本历史"),
    (r"^View Checkouts for (.+)$", "查看 {0} 的检出"),
    (r"^Project Access List for (.+)$", "{0} 的项目访问列表"),
    (r'^Select Local Project Location for Repository "(.+)"$', '为仓库“{0}”选择本地项目位置'),
    (r"^Select Local Project Location for Repository (.+)$", "为仓库 {0} 选择本地项目位置"),
    (r"^Specify Repository Name from server: (.+)$", "指定服务器上的仓库名称：{0}"),
    (r"^Specify Users for Repository: (.+)$", "为仓库指定用户：{0}"),
    (r"^Merge '(.+)'$", "合并“{0}”"),
    (r"^Replace '(.+)'$", "替换“{0}”"),
    (r"^Resolve Both Changed Conflict$", "解决双方均已更改的冲突"),
    (r"^Resolve External Conflict$", "解决外部冲突"),
    (r"^Resolve (.+) Conflict$", "解决冲突：{0}"),
    (r"^FID DbViewer: (.+)$", "FID 数据库查看器：{0}"),
    (r"^FID DbViewer:$", "FID 数据库查看器："),
    (r"^Cut from Clipboard (.+) Failed$", "从剪贴板剪切 {0} 失败"),
    (r"^Close (.+) Failed$", "关闭 {0} 失败"),
    (r'^Task Failed - "(.+)"$', '任务失败 - “{0}”'),
    (r"^Task Failed - (.+)$", "任务失败 - {0}"),
    (r"^Can't open (.+)$", "无法打开 {0}"),
    (r"^Cannot open VT Session: (.+)$", "无法打开 VT 会话：{0}"),
    (r"^Checkout VT Session Failed: (.+)$", "检出 VT 会话失败：{0}"),
    (r"^Archiving Project: (.+)$", "正在归档项目：{0}"),
    (r"^Restoring Project: (.+)$", "正在恢复项目：{0}"),
    (r"^Opening VT Session: (.+)$", "正在打开 VT 会话：{0}"),
    (r"^Checking Out (.+)$", "正在检出 {0}"),
    (r"^Setting Language: (.+)$", "正在设置语言：{0}"),
    (r"^Load PDB for (.+)$", "为 {0} 加载 PDB"),
    (r"^Connecting to (.+)$", "正在连接到 {0}"),
    (r"^Copy (.+)$", "复制 {0}"),
    (r"^Opening Archive (.+)$", "正在打开归档 {0}"),
    (r"^Changing Graph Layout to (.+)$", "正在将图形布局更改为 {0}"),
    (r"^BSim Connecting to (.+)$", "BSim 正在连接到 {0}"),
    (r"^Add To Program:\s+(.+)$", "添加到程序：{0}"),
    (r"^Save As \((.+)\)$", "另存为（{0}）"),
    (r"^Export (.+)$", "导出 {0}"),
    (r"^View (.+)$", "查看 {0}"),
    (r"^Close View (.+)$", "关闭视图 {0}"),
    (r"^Working Off-Line\s*(.*)$", "离线工作{0}"),
    (r"^Active Tree Filter: (.+)$", "活动树筛选器：{0}"),
    (r"^Error Opening (.+)$", "打开 {0} 出错"),
    (r"^Error reloading script: (.+)$", "重新加载脚本出错：{0}"),
    (r"^Error setting read-only state for (.+)$", "设置 {0} 的只读状态出错"),
    (r"^Problem loading (.+)$", "加载 {0} 时出现问题"),
    (r"^Choose (.+)$", "选择 {0}"),
    (r"^Select File For Export: (.+)$", "选择要导出的文件：{0}"),
    # status messages with dynamic values
    (r"^Packed database cache: (.+)$", "打包数据库缓存：{0}"),
    (r"^Indexing (.+)$", "正在建立索引 {0}"),
    (r"^Last Modified (.+)$", "最后修改：{0}"),
    (r"^Undo (.+)$", "撤销 {0}"),
    (r"^Redo (.+)$", "重做 {0}"),
    (r"^Plugin (.+) did not register a service handler for: interface (.+)$", "插件 {0} 未注册接口 {1} 的服务处理程序"),
    (r"^\[Loading Incrementally\] Done filtering Snapshots \((\d+) rows\)$", "[增量加载中] 筛选快照完成（{0} 行）"),
    (r"^Done filtering Snapshots \((\d+) rows\)$", "筛选快照完成（{0} 行）"),
    (r"^\[Loading Incrementally\] Done sorting$", "[增量加载中] 排序完成"),
    (r"^\[Loading Incrementally\] Done filtering (.+) \((\d+) rows\)$", "[增量加载中] 筛选 {0} 完成（{1} 行）"),
    (r"^Opening project: (.+)$", "正在打开项目：{0}"),
    (r"^Reopening project: (.+)$", "正在重新打开项目：{0}"),
    (r"^Opening (.+)$", "正在打开 {0}"),
    (r"^Ghidra startup complete \((\d+) ms\)$", "Ghidra 启动完成（{0} 毫秒）"),
    (r"^Ghidra: (.+)$", "Ghidra：{0}"),
    (r"^Done filtering (.+) \((\d+) rows\)$", "筛选 {0} 完成（{1} 行）"),
    (r"^(\d+) rows$", "{0} 行"),
    # plugin's own dialogs, messages and statistics
    (r"^Language pack reloaded: (.+) \((\d+) translations\)$", "语言包已重新加载：{0}（{1} 条翻译）"),
    (r"^Exported (\d+) untranslated strings to:$", "已导出 {0} 条未翻译字符串到："),
    (r"^Failed to export untranslated strings: (.*)$", "导出未翻译字符串失败：{0}"),
    (r"^Ghidra I18n failed to initialize: (.*)$", "Ghidra 国际化初始化失败：{0}"),
    (r"^Enabled: true$", "已启用：是"),
    (r"^Enabled: false$", "已启用：否"),
    (r"^Translate tooltips: true$", "翻译工具提示：是"),
    (r"^Translate tooltips: false$", "翻译工具提示：否"),
    (r"^Translate borders: true$", "翻译带标题边框：是"),
    (r"^Translate borders: false$", "翻译带标题边框：否"),
    (r"^Collect missing: true$", "收集未翻译字符串：是"),
    (r"^Collect missing: false$", "收集未翻译字符串：否"),
    (r"^Translator installed: true$", "翻译器已安装：是"),
    (r"^Translator installed: false$", "翻译器已安装：否"),
    (r"^Locale: (.*)$", "区域设置：{0}"),
    (r"^Pack source: (.*)$", "语言包来源：{0}"),
    (r"^Translations: (.*)$", "翻译条目数：{0}"),
    (r"^Context overrides: (.*)$", "上下文覆盖数：{0}"),
    (r"^Pattern rules: (.*)$", "模式规则数：{0}"),
    (r"^Pack version: (.*)$", "语言包版本：{0}"),
    (r"^Untranslated collected: (.*)$", "已收集未翻译数：{0}"),
    (r"^Auto-export file: (.*)$", "自动导出文件：{0}"),
    (r"^User packs dir: (.*)$", "用户语言包目录：{0}"),
    (r"^Tracked components: (.*)$", "已跟踪组件数：{0}"),
    (r"^Load errors:$", "加载错误："),
    # version tracking dynamic titles / labels
    (r"^Version Tracking Markup Items - \[Session: (.*)\] -(\d+) markup items$", "版本跟踪标记项 - [会话：{0}] -{1} 个标记项"),
    (r"^Version Tracking Implied Matches - \[Session: (.*)\] -(\d+) matches$", "版本跟踪隐含匹配 - [会话：{0}] -{1} 个匹配"),
    (r"^Version Tracking Matches - \[Session: (.*)\] - (\d+) matches$", "版本跟踪匹配 - [会话：{0}] - {1} 个匹配"),
    (r"^Version Tracking Impli\.\.\.$", "版本跟踪隐含..."),
    (r"^Version Tracking Marku\.\.\.$", "版本跟踪标记..."),
    # runtime information dialog tabs/headers
    (r"^Extension Point Info \((\d+)\)$", "扩展点信息（{0}）"),
    (r"^Loaded \((\d+)\)$", "已加载（{0}）"),
    (r"^False Positives \((\d+)\)$", "误报（{0}）"),
    # code browser status strings
    (r"^Current Instruction: (.*)$", "当前指令：{0}"),
    (r"^(FUN_[0-9a-fA-F]+) \(double-click to go to function entry\)$", "{0}（双击转到函数入口）"),
    (r"^# Conflicting$", "# 冲突"),
    (r"^# Conflicting - The number of unique associations with either the same source or same destination address$", "# 冲突 - 具有相同源地址或相同目标地址的唯一关联数量"),
])

# Exact strings that should never be translated (technical tokens, product names).
IGNORE = [
    "Ghidra",
    "GhidraScript",
    "GhidraURL",
    "GhidraGo",
    "GhidraI18n",
    "PCode",
    "Pcode",
    "Sleigh",
    "BSim",
    "BSimDB",
    "XRef",
    "URL",
    "URI",
    "OSGi",
    "PDB",
    "ELF",
    "PE",
    "MZ",
    "Mach-O",
    "MSCOFF",
    "DEX",
    "APK",
    "JAR",
    "ZIP",
    "DLL",
    "EXE",
    "SHA-1",
    "SHA-256",
    "SHA-384",
    "SHA-512",
    "MD2",
    "MD5",
    "CRC-16",
    "CRC-16-CCITT",
    "CRC-32",
    "Adler-32",
    "Java",
    "Python",
    "C++",
    "C",
    "EXT",
    "MEM",
    "REG",
    "STACK",
    "OTHER",
    "VT100",
    "CDT",
    "Eclipse",
    "VSCode",
    "Visual Studio Code",
    "GhidraGoPlugin Exception",
    "PyGhidra",
    "i18n",
]

# Patterns that should never be translated.
IGNORE_PATTERNS = [
    r"^(?=.*[0-9])[0-9a-fA-F]{2,}$",   # hex numbers (must contain a digit)
    r"^0x[0-9a-fA-F]+$",         # hex literals
    r"^[0-9.,+\-]+$",            # numbers
    r"^[A-Za-z0-9_.\-/\\:]+\.(java|class|jar|html|txt|json|xml|png|gif|properties|exe|dll|so|dylib|bin|sys|reloc|fptable)$",
    r"^\.[A-Za-z0-9_-]+$",
    r"^FUN_[0-9a-fA-F_]+$",
    r"^https?://.*$",
    r"^[A-Z]:[\\/].*$",          # windows paths
    r"^/.*$",                    # unix paths
    r"^[A-Z]\.\.\.$",              # truncated single-letter labels
    r"^[A-Z]{2,5}(?: [A-Z0-9]+,[A-Z0-9]+)+$",  # uppercase assembly operands
]
