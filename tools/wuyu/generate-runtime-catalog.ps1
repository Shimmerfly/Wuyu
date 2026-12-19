param(
    [string]$SourceRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path,
    [string]$BaselineCatalog = (Join-Path $PSScriptRoot 'baseline-catalog.js'),
    [string]$Output = (Join-Path $SourceRoot 'app\src\main\java\dev\ujhhgtg\wekit\activity\settings\wuyu\WuyuCatalog.kt')
)

$ErrorActionPreference = 'Stop'
$text = Get-Content -LiteralPath $BaselineCatalog -Raw
$catalogMatch = [regex]::Match($text, '(?m)^window\.CATALOG = (?<json>\[.+\]);$')
if (!$catalogMatch.Success) { throw 'Missing CATALOG array in baseline' }
$baseline = @(ConvertFrom-Json -InputObject $catalogMatch.Groups['json'].Value)
$additions = @(Get-Content -LiteralPath (Join-Path $PSScriptRoot 'catalog-1.1.json') -Raw | ConvertFrom-Json)
$new12 = @(Get-Content -LiteralPath (Join-Path $PSScriptRoot 'catalog-1.2.json') -Raw | ConvertFrom-Json)
$additions += $new12
$menuText = Get-Content -LiteralPath (Join-Path $SourceRoot 'app\src\main\java\dev\ujhhgtg\wekit\activity\settings\wuyu\WuyuMenu.kt') -Raw
$categoryIds = @([regex]::Matches($menuText, 'WuyuCategory\("(?<id>[^"]+)"') | ForEach-Object { $_.Groups['id'].Value })
if (@($categoryIds | Sort-Object -Unique).Count -ne $categoryIds.Count) { throw 'Duplicate category ID' }
$categoryOverrides = @{
    '隐藏联系人' = 'privacy'; '显隐全部对话' = 'privacy'; '批量隐藏对话' = 'privacy'
    '主题' = 'themes'; '主页侧滑面板' = 'themes'
    '表情面板' = 'stickers'; '解除单个表情数量上限' = 'stickers'
    '「添加的单个表情」管理器增强' = 'stickers'; '表情消息以图片打开' = 'stickers'
    '拦截异常大小贴纸表情' = 'stickers'; '表情游戏控制' = 'stickers'
    '保存表情到本地' = 'stickers'
    '朋友圈防撤回' = 'unrecall'; '朋友圈评论防撤回' = 'unrecall'
}
$featureRoot = Join-Path $SourceRoot 'app\src\main\java\dev\ujhhgtg\wekit\features'
$pattern = '(?s)override\s+val\s+technicalId\s*=\s*"(?<id>[^"]+)".*?override\s+val\s+nameRes\s*=\s*R\.string\.(?<res>\w+).*?override\s+val\s+categoryIds\s*=\s*listOf\((?<cats>[^)]*)\)'
$sourceItems = @(
    Get-ChildItem -LiteralPath $featureRoot -Filter '*.kt' -Recurse |
        Sort-Object FullName |
        ForEach-Object {
            $source = Get-Content -LiteralPath $_.FullName -Raw
            $declarations = [regex]::Matches($source, '(?m)^\s*(?:(?:internal|private|public)\s+)?object\s+(?<name>\w+)\s*:\s*(?<base>\w+)\s*\(')
            foreach ($match in [regex]::Matches($source, $pattern)) {
                $declaration = @($declarations | Where-Object { $_.Index -le $match.Index })[-1]
                if (!$declaration) { throw "Missing object declaration in $($_.FullName)" }
                $relativePath = $_.FullName.Substring($featureRoot.Length + 1).Replace('\', '/')
                $identity = "$relativePath#$($declaration.Groups['name'].Value)"
                $digest = [Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($identity))
                [pscustomobject]@{
                    id = 'f' + [Convert]::ToHexString($digest).Substring(0, 12).ToLowerInvariant()
                    technicalId = $match.Groups['id'].Value
                    kind = if ($declaration.Groups['base'].Value -eq 'ApiFeature') { 'internal' } else { 'setting' }
                }
            }
        }
)

if ($baseline.Count -ne 262 -or $sourceItems.Count -ne ($baseline.Count + $additions.Count)) { throw "Catalog/source count mismatch: baseline=$($baseline.Count), additions=$($additions.Count), sources=$($sourceItems.Count)" }
$sourceById = @{}
foreach ($item in $sourceItems) {
    if ($sourceById.ContainsKey($item.id)) { throw "Duplicate source ID $($item.id)" }
    $sourceById[$item.id] = $item
}
if (@($sourceItems.technicalId | Sort-Object -Unique).Count -ne $sourceItems.Count) { throw 'Duplicate technical ID' }

function Quote-Kotlin([string]$value) {
    $value = $value.Replace('\', '\\').Replace('"', '\"').Replace('$', '\$')
    $value = $value.Replace("`r", '\r').Replace("`n", '\n')
    return '"' + $value + '"'
}

$lines = [Collections.Generic.List[string]]::new()
$lines.Add('package dev.ujhhgtg.wekit.activity.settings.wuyu')
$lines.Add('')
$lines.Add('data class WuyuCatalogEntry(')
$lines.Add('    val technicalId: String,')
$lines.Add('    val title: String,')
$lines.Add('    val description: String,')
$lines.Add('    val categoryId: String,')
$lines.Add('    val isSetting: Boolean,')
$lines.Add(')')
$lines.Add('')
$lines.Add('object WuyuCatalog {')
$lines.Add('    val entries: List<WuyuCatalogEntry> = listOf(')
$included = [Collections.Generic.HashSet[string]]::new()
foreach ($item in $additions) {
    if ($item.category -notin $categoryIds) { throw "Unknown new feature category $($item.category)" }
    $source = @($sourceItems | Where-Object technicalId -eq $item.technicalId)
    if ($source.Count -ne 1 -or $source[0].kind -ne 'setting') { throw "Missing/invalid new feature $($item.technicalId)" }
    if (!$included.Add($source[0].technicalId)) { throw "Duplicate new feature $($item.technicalId)" }
    $lines.Add("        WuyuCatalogEntry($(Quote-Kotlin $item.technicalId), $(Quote-Kotlin $item.title), $(Quote-Kotlin $item.description), $(Quote-Kotlin $item.category), true),")
}
foreach ($item in $baseline) {
    $source = $sourceById[$item.id]
    if (!$source -or $source.kind -ne $item.kind) { throw "Source mismatch for $($item.id)" }
    if (!$included.Add($source.technicalId)) { throw "Duplicate feature $($source.technicalId)" }
    $title = ([string]$item.name) -replace '微[XxＸｘ]', 'Wuyu'
    if ($source.technicalId -eq '防撤回') { $title = '防撤回1' }
    $description = ([string]$item.description) -replace '微[XxＸｘ]', 'Wuyu'
    $description = switch ($source.technicalId) {
        '自动添加附近的人' { '勾选附近联系人，按问候语与间隔提交好友申请，显示结果并支持停止' }
        '分享进化' { '管理本功能快捷分享目标，选择后进入微信发送确认；显示受系统支持影响' }
        '美化组件按下效果' { '为可点击组件补充波纹反馈，支持后设点击状态与复用视图' }
        '防撤回' { '保留消息并添加原有撤回标记，可保留自己主动撤回的消息；与防撤回2、3互斥' }
        '主页侧滑面板' { '主页侧滑面板，支持卡片编排以及定时消息、红包统计快捷入口' }
        '解除单个表情数量上限' { '自选本地表情数量上限或不限；同步与下载结果取决于服务器' }
        '隐藏联系人' { '原有隐藏联系人模式，保留现有设置；与密友2互斥' }
        default { $description }
    }
    if ($title -match '(?i)we' -or $description -match '(?i)we') { throw "Forbidden menu text in $($item.id)" }
    $description = $description.Replace('\n', "`n")
    $setting = if ($item.kind -eq 'setting') { 'true' } else { 'false' }
    $category = if ($categoryOverrides.ContainsKey($source.technicalId)) { $categoryOverrides[$source.technicalId] } else { $item.category }
    if ($setting -eq 'true' -and $category -notin $categoryIds) { throw "Unknown feature category $category" }
    $lines.Add("        WuyuCatalogEntry($(Quote-Kotlin $source.technicalId), $(Quote-Kotlin $title), $(Quote-Kotlin $description), $(Quote-Kotlin $category), $setting),")
}
if ($included.Count -ne $sourceItems.Count) { throw 'Some source features were not included' }
$lines.Add('    )')
$lines.Add('    val byTechnicalId: Map<String, WuyuCatalogEntry> = entries.associateBy { it.technicalId }')
$lines.Add('    val addedIn12: Set<String> = setOf(')
foreach ($item in $new12) { $lines.Add("        $(Quote-Kotlin $item.technicalId),") }
$lines.Add('    )')
$lines.Add('}')

$parent = Split-Path -Parent $Output
New-Item -ItemType Directory -Path $parent -Force | Out-Null
[IO.File]::WriteAllLines($Output, $lines, [Text.UTF8Encoding]::new($false))
$settings = @($baseline | Where-Object kind -eq 'setting').Count
$internal = @($baseline | Where-Object kind -eq 'internal').Count
if ($settings -ne 218 -or $internal -ne 44) { throw "Unexpected counts: $settings settings, $internal internals" }
Write-Output "WUYU_CATALOG_OK: $($settings + $additions.Count) settings, $internal internals"
