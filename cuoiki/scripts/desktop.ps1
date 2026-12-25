param([switch]$SelfTest, [switch]$PyTorch)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[Windows.Forms.Application]::EnableVisualStyles()

$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$culture = [Globalization.CultureInfo]::InvariantCulture
$script:state = 'loading'
$script:results = @()
$script:worker = $null
$script:pending = $null
$script:startupError = ''
$script:launch = $null
$script:launcher = $null
$script:queued = $false
$script:clock = [Diagnostics.Stopwatch]::StartNew()
$script:stage = 'Đang chuẩn bị Hybrid'
$script:inputHint = 0
$script:lastReport = -10
$script:timeoutSeconds = 900
if ($SelfTest) {
    Write-Host '[SelfTest] Kiểm thử tự động, không mở cửa sổ để thao tác.'
    Write-Host '[SelfTest] Để sử dụng giao diện, chạy desktop.bat không kèm -SelfTest.'
}

$form = [Windows.Forms.Form]::new()
$form.Text = 'Sàng lọc URL phishing'
$form.ClientSize = [Drawing.Size]::new(950, 650)
$form.MinimumSize = [Drawing.Size]::new(795, 545)
$form.StartPosition = 'CenterScreen'
$form.Font = [Drawing.Font]::new('Segoe UI', 10)
$form.BackColor = [Drawing.Color]::FromArgb(245, 248, 249)
$form.ForeColor = [Drawing.Color]::FromArgb(25, 45, 58)

$panel = [Windows.Forms.TableLayoutPanel]::new()
$panel.Dock = 'Fill'
$panel.Padding = [Windows.Forms.Padding]::new(24, 16, 24, 14)
$panel.ColumnCount = 1
$panel.RowCount = 7
foreach ($height in @(46, 32, 122, 47)) {
    [void]$panel.RowStyles.Add([Windows.Forms.RowStyle]::new('Absolute', $height))
}
[void]$panel.RowStyles.Add([Windows.Forms.RowStyle]::new('Percent', 100))
[void]$panel.RowStyles.Add([Windows.Forms.RowStyle]::new('Absolute', 38))
[void]$panel.RowStyles.Add([Windows.Forms.RowStyle]::new('Absolute', 25))
$form.Controls.Add($panel)

function Add-Label([string]$text, [int]$row) {
    $label = [Windows.Forms.Label]::new()
    $label.Text = $text
    $label.Dock = 'Fill'
    $label.TextAlign = 'MiddleLeft'
    $panel.Controls.Add($label, 0, $row)
    return $label
}
$title = Add-Label 'Sàng lọc URL phishing' 0
$title.Font = [Drawing.Font]::new('Segoe UI', 23, [Drawing.FontStyle]::Bold)
[void](Add-Label 'Hybrid CNN–BiLSTM chạy offline. Dán hoặc mở tệp TXT, mỗi dòng một URL.' 1)
$status = Add-Label 'Đang khởi động Python… Có thể nhập URL và bấm Kiểm tra ngay.' 5
$footer = Add-Label 'Chỉ dùng để sàng lọc. Mô hình có thể báo nhầm URL hợp lệ có đường dẫn con.' 6
$footer.ForeColor = [Drawing.Color]::FromArgb(66, 83, 95)

$inputBox = [Windows.Forms.TextBox]::new()
$inputBox.Multiline = $true
$inputBox.AcceptsReturn = $true
$inputBox.ScrollBars = 'Vertical'
$inputBox.Dock = 'Fill'
$inputBox.AccessibleName = 'Danh sách URL, mỗi dòng một địa chỉ'
$panel.Controls.Add($inputBox, 0, 2)

$actions = [Windows.Forms.FlowLayoutPanel]::new()
$actions.Dock = 'Fill'
$actions.WrapContents = $false
$panel.Controls.Add($actions, 0, 3)
function Add-Action([string]$text) {
    $button = [Windows.Forms.Button]::new()
    $button.Text = $text
    $button.Size = [Drawing.Size]::new(119, 34)
    $button.Margin = [Windows.Forms.Padding]::new(0, 5, 10, 3)
    $actions.Controls.Add($button)
    return $button
}
$scan = Add-Action 'Kiểm tra'
$scan.FlatStyle = 'Flat'
$scan.BackColor = [Drawing.Color]::FromArgb(19, 99, 91)
$scan.ForeColor = [Drawing.Color]::White
$open = Add-Action 'Mở tệp TXT'
$example = Add-Action 'Dùng ví dụ'
$export = Add-Action 'Xuất CSV'
$demoUrls = @('https://example.org/', 'https://example.test/account/verify')

$grid = [Windows.Forms.DataGridView]::new()
$grid.Dock = 'Fill'
$grid.BackgroundColor = [Drawing.Color]::White
$grid.ReadOnly = $true
$grid.AllowUserToAddRows = $false
$grid.AllowUserToDeleteRows = $false
$grid.RowHeadersVisible = $false
$grid.SelectionMode = 'FullRowSelect'
$grid.MultiSelect = $false
$grid.RowTemplate.Height = 27
$grid.AccessibleName = 'Kết quả chấm điểm'
$grid.AlternatingRowsDefaultCellStyle.BackColor = [Drawing.Color]::FromArgb(240, 247, 246)
foreach ($column in @(@('number', 'STT', 50), @('url', 'URL', 305), @('score', 'Điểm phishing', 116),
                       @('threshold', 'Ngưỡng', 87), @('label', 'Kết quả', 145))) {
    $index = $grid.Columns.Add($column[0], $column[1])
    $grid.Columns[$index].Width = $column[2]
    $grid.Columns[$index].SortMode = 'NotSortable'
}
$grid.Columns['url'].AutoSizeMode = 'Fill'
$grid.Columns['url'].MinimumWidth = 185
$panel.Controls.Add($grid, 0, 4)

function Update-Buttons {
    $scan.Enabled = $script:state -in @('loading','ready')
    $scan.Text = if ($script:queued) { 'Hủy chờ' } else { 'Kiểm tra' }
    $export.Enabled = $script:state -eq 'ready' -and $script:results.Count -gt 0
    $open.Enabled = $script:state -ne 'scanning' -and -not $script:queued
    $example.Enabled = $open.Enabled
    $inputBox.ReadOnly = -not $open.Enabled
}

function Show-LoadStatus {
    $elapsed = [int][Math]::Floor($script:clock.Elapsed.TotalSeconds)
    $hint = if ($script:queued) { 'Đã nhận yêu cầu, sẽ tự chấm khi sẵn sàng.' }
            else { 'Có thể nhập URL và bấm Kiểm tra ngay.' }
    $status.Text = "$($script:stage) ($elapsed giây). $hint"
    if ($SelfTest -and ($elapsed - $script:lastReport -ge 10)) {
        Write-Host "[SelfTest +$elapsed s] $($script:stage)…"
        $script:lastReport = $elapsed
    }
}

function Start-Worker {
    $info = [Diagnostics.ProcessStartInfo]::new()
    $node = Get-Command node.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    $modelDir = Join-Path $project 'runs\bench_hybrid_s42'
    $local = Join-Path $PSScriptRoot 'desktop_local.mjs'
    if (-not $PyTorch -and $node -and (Test-Path -LiteralPath $local) -and
        (Test-Path -LiteralPath "$modelDir\model.pt") -and (Test-Path -LiteralPath "$modelDir\metrics.json")) {
        $info.FileName = $node.Source
        $info.Arguments = 'scripts\desktop_local.mjs'
        $script:stage = 'Đang khởi động Hybrid trên CPU'
    } else {
        $preferred = Join-Path $project '.runtime\python313-16\python.exe'
        $portable = Join-Path $project '.runtime\python313\python.exe'
        $python = if ($env:PHISH_PYTHON) { $env:PHISH_PYTHON }
                  elseif (Test-Path -LiteralPath $preferred -PathType Leaf) { $preferred }
                  elseif (Test-Path -LiteralPath $portable -PathType Leaf) { $portable }
                  else { (Get-Command python.exe -ErrorAction Stop).Source }
        $info.FileName = $python
        $info.Arguments = '-B -u -m phishing_dl.desktop_worker'
        $script:stage = 'Đang khởi động Python'
    }
    $info.WorkingDirectory = $project
    $info.StandardOutputEncoding = $utf8
    $info.StandardErrorEncoding = [Text.Encoding]::UTF8
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.EnvironmentVariables['PYTHONPATH'] = Join-Path $project 'src'
    $info.EnvironmentVariables['PYTHONIOENCODING'] = 'utf-8'
    foreach ($variable in @('OMP_NUM_THREADS', 'OPENBLAS_NUM_THREADS', 'MKL_NUM_THREADS')) {
        $info.EnvironmentVariables[$variable] = '1'
    }
    $info.EnvironmentVariables['KMP_DUPLICATE_LIB_OK'] = 'TRUE'
    $info.EnvironmentVariables['PHISH_DESKTOP_PROGRESS'] = '1'
    if ($SelfTest) { Write-Host "[SelfTest] $($info.FileName)" }
    # Không để Windows chờ nạp thư viện trên luồng giao diện.
    $script:launcher = [PowerShell]::Create()
    [void]$script:launcher.AddScript({
        param($startInfo)
        $ErrorActionPreference = 'Stop'
        [Diagnostics.Process]::Start($startInfo)
    }).AddArgument($info)
    $script:launch = $script:launcher.BeginInvoke()
}

function Connect-Worker {
    $started = $script:launcher.EndInvoke($script:launch)
    $script:launch = $null
    if ($started.Count -ne 1) { throw 'Không mở được tiến trình chấm điểm.' }
    $script:worker = $started[0]
    $script:launcher.Dispose()
    $script:launcher = $null
    $script:stderr = $script:worker.StandardError.ReadToEndAsync()
    $script:writer = [IO.StreamWriter]::new($script:worker.StandardInput.BaseStream, $utf8)
    $script:pending = $script:worker.StandardOutput.ReadLineAsync()
}

function Start-Scan {
    if ($script:queued) {
        $script:queued = $false
        Update-Buttons
        Show-LoadStatus
        return
    }
    if ($script:state -notin @('loading','ready')) { return }
    $urls = @($inputBox.Lines | ForEach-Object { $_.Trim() } | Where-Object { $_.Length -gt 0 })
    if ($urls.Count -lt 1 -or $urls.Count -gt 2000) {
        $status.Text = 'Nhập từ 1 đến 2.000 URL, mỗi dòng một địa chỉ.'
        if ($script:state -eq 'loading') { $script:inputHint = $script:clock.Elapsed.TotalSeconds + 3 }
        [void]$inputBox.Focus()
        return
    }
    if ($script:state -eq 'loading') {
        $script:inputHint = 0
        $script:queued = $true
        Update-Buttons
        Show-LoadStatus
        return
    }
    $script:results = @()
    $grid.Rows.Clear()
    $script:state = 'scanning'
    Update-Buttons
    $status.Text = "Đang chấm điểm $($urls.Count) URL…"
    try {
        $script:writer.WriteLine((ConvertTo-Json @{ urls = $urls } -Compress))
        $script:writer.Flush()
        $script:pending = $script:worker.StandardOutput.ReadLineAsync()
    } catch {
        $script:state = 'failed'
        $status.Text = 'Tiến trình mô hình đã dừng. Đóng và mở lại công cụ.'
        Update-Buttons
    }
}

function Show-Results($rows) {
    $script:results = @($rows)
    $grid.SuspendLayout()
    try {
        foreach ($row in $script:results) {
            $score = if ($row.error) { '' } else { ([double]$row.phishing_score).ToString('F5', $culture) }
            $threshold = if ($row.error) { '' } else { ([double]$row.threshold).ToString('F5', $culture) }
            $label = if ($row.error) { 'URL không hợp lệ' }
                     elseif ($row.classification -eq 'phishing') { 'Nghi phishing' }
                     else { 'Benign' }
            $index = $grid.Rows.Add([object[]]@($row.input, $row.url, $score, $threshold, $label))
            $cell = $grid.Rows[$index].Cells['label']
            $cell.ToolTipText = $row.error
            if ($row.classification -eq 'phishing') {
                $cell.Style.ForeColor = [Drawing.Color]::FromArgb(155, 47, 37)
            }
        }
    } finally { $grid.ResumeLayout() }
    $flagged = @($script:results | Where-Object classification -eq 'phishing').Count
    $invalid = @($script:results | Where-Object { $_.error }).Count
    $scored = $script:results.Count - $invalid
    $status.Text = "Đã chấm $scored URL. Nghi phishing: $flagged. Không hợp lệ: $invalid."
}

function Save-Results([string]$path) {
    $script:results | ForEach-Object {
        $url = [string]$_.url
        if ($url -match '^[=+\-@]') { $url = "'" + $url }
        [pscustomobject][ordered]@{
            input = $_.input
            url = $url
            phishing_score = if ($_.error) { '' } else { ([double]$_.phishing_score).ToString('G17', $culture) }
            threshold = if ($_.error) { '' } else { ([double]$_.threshold).ToString('G17', $culture) }
            classification = $_.classification
            error = $_.error
        }
    } | Export-Csv -LiteralPath $path -NoTypeInformation -Encoding UTF8
}

$timer = [Windows.Forms.Timer]::new()
$timer.Interval = 120
$timer.Add_Tick({
    try {
        if ($script:state -eq 'loading') {
            if ($script:clock.Elapsed.TotalSeconds -ge $script:timeoutSeconds) {
                throw "Hết thời gian chờ ở bước $($script:stage)."
            }
            if ($script:clock.Elapsed.TotalSeconds -gt $script:inputHint) { Show-LoadStatus }
            if ($script:launch -and $script:launch.IsCompleted) { Connect-Worker }
        }
        if (-not $script:pending -or -not $script:pending.IsCompleted) { return }
        $line = $script:pending.GetAwaiter().GetResult()
        $script:pending = $null
        if ($null -eq $line) {
            if ($script:stderr.IsCompleted) {
                $last = ($script:stderr.Result.Trim() -split '\r?\n')[-1]
                if ($last) { throw $last }
            }
            throw 'Tiến trình chấm điểm đã dừng.'
        }
        $message = ConvertFrom-Json $line
        switch ($message.type) {
            'progress' {
                $script:stage = switch ($message.stage) {
                    'libraries' { 'Đang nạp PyTorch và thư viện CPU' }
                    'model'     { 'Đang đọc trọng số Hybrid' }
                    'warmup'    { 'Đang chạy thử Hybrid' }
                    default     { 'Đang chuẩn bị mô hình' }
                }
                $script:lastReport = -10
                Show-LoadStatus
                $script:pending = $script:worker.StandardOutput.ReadLineAsync()
            }
            'ready' {
                $script:state = 'ready'
                $status.Text = 'Sẵn sàng. Nhập URL để kiểm tra.'
                if ($SelfTest) { Write-Host "[SelfTest] Đã nạp $($message.model). Đang kiểm tra dự đoán và CSV…" }
                if ($script:queued) { $script:queued = $false; Start-Scan }
            }
            'scoring' {
                $status.Text = "Đã chấm $($message.done)/$($message.total) URL…"
                $script:pending = $script:worker.StandardOutput.ReadLineAsync()
            }
            'result' { Show-Results $message.rows; $script:state = 'ready' }
            'error' {
                $script:startupError = $message.message
                $status.Text = $message.message
                $script:state = if ($script:state -eq 'loading') { 'failed' } else { 'ready' }
            }
            default { throw 'Phản hồi từ mô hình không hợp lệ.' }
        }
    } catch {
        $script:pending = $null
        $script:startupError = $_.Exception.Message
        $script:state = 'failed'
        $status.Text = "$($script:startupError) Kiểm tra môi trường rồi mở lại ứng dụng."
    }
    if ($script:state -eq 'failed') {
        $script:queued = $false
        if ($script:worker -and -not $script:worker.HasExited) { $script:worker.Kill() }
    }
    Update-Buttons
})
$scan.Add_Click({ Start-Scan })
$example.Add_Click({ $inputBox.Text = $demoUrls -join [Environment]::NewLine })
$open.Add_Click({
    $dialog = [Windows.Forms.OpenFileDialog]::new()
    try {
        $dialog.Filter = 'Tệp TXT (*.txt)|*.txt'
        if ($dialog.ShowDialog($form) -eq 'OK') { $inputBox.Text = [IO.File]::ReadAllText($dialog.FileName, $utf8) }
    } catch { $status.Text = "Không đọc được tệp TXT: $($_.Exception.Message)" }
    finally { $dialog.Dispose() }
})
$export.Add_Click({
    $dialog = [Windows.Forms.SaveFileDialog]::new()
    try {
        $dialog.Filter = 'Tệp CSV (*.csv)|*.csv'
        $dialog.FileName = 'ket_qua_url.csv'
        if ($dialog.ShowDialog($form) -eq 'OK') {
            Save-Results $dialog.FileName
            $status.Text = "Đã lưu $($script:results.Count) dòng vào tệp CSV."
        }
    } catch { $status.Text = "Không lưu được tệp CSV: $($_.Exception.Message)" }
    finally { $dialog.Dispose() }
})

try {
    Update-Buttons
    try { Start-Worker; $timer.Start() }
    catch {
        $script:startupError = $_.Exception.Message
        $script:state = 'failed'
        $status.Text = "Không mở được mô hình. $($script:startupError)"
        Update-Buttons
    }
    if ($SelfTest) {
        if ($script:state -ne 'loading') { throw $script:startupError }
        $inputBox.Text = ($demoUrls + '=1+2') -join [Environment]::NewLine
        Start-Scan
        if (-not $script:queued -or $open.Enabled) { throw 'Không xếp được yêu cầu khi đang tải.' }
        Start-Scan
        if ($script:queued -or -not $open.Enabled) { throw 'Không hủy được yêu cầu chờ.' }
        Start-Scan
        while ($script:state -eq 'loading') {
            [Windows.Forms.Application]::DoEvents()
            Start-Sleep -Milliseconds 50
        }
        if ($script:state -eq 'failed') { throw "Worker did not start: $($script:startupError)" }
        $deadline = [DateTime]::UtcNow.AddSeconds(90)
        while ($script:state -eq 'scanning' -and [DateTime]::UtcNow -lt $deadline) {
            [Windows.Forms.Application]::DoEvents()
            Start-Sleep -Milliseconds 50
        }
        if ($script:state -ne 'ready' -or -not $scan.Enabled -or -not $export.Enabled -or $grid.Rows.Count -ne 3 -or $script:results[0].classification -ne 'benign' -or
            $script:results[1].classification -ne 'phishing' -or -not $script:results[2].error) {
            throw "Unexpected predictions: $($script:startupError)"
        }
        $path = Join-Path $project '.build\desktop-smoke.csv'
        [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))
        Save-Results $path
        $saved = @(Import-Csv -LiteralPath $path)
        if ($saved.Count -ne 3 -or $saved[2].url -ne "'=1+2") { throw 'CSV validation failed' }
        $form.ShowInTaskbar = $false
        $form.Show()
        [Windows.Forms.Application]::DoEvents()
        $form.PerformLayout()
        $bitmap = [Drawing.Bitmap]::new($form.Width, $form.Height)
        try {
            $form.DrawToBitmap($bitmap, [Drawing.Rectangle]::new(0, 0, $bitmap.Width, $bitmap.Height))
            $bitmap.Save((Join-Path $project '.build\desktop-smoke.png'))
        } finally { $bitmap.Dispose(); $form.Hide() }
        $firstWorker = $script:worker.Id
        $inputBox.Text = 'https://example.org/đường-dẫn'
        Start-Scan
        while ($script:state -eq 'scanning' -and [DateTime]::UtcNow -lt $deadline) {
            [Windows.Forms.Application]::DoEvents()
            Start-Sleep -Milliseconds 50
        }
        if ($script:worker.Id -ne $firstWorker -or $grid.Rows.Count -ne 1 -or
            $script:results[0].url -ne $inputBox.Text -or $script:results[0].error) {
            throw "Repeated scan or UTF-8 roundtrip failed: $($script:startupError)"
        }
        'Desktop, worker and CSV smoke test passed.'
    } else {
        [Windows.Forms.Application]::Run($form)
    }
} finally {
    $timer.Stop()
    $timer.Dispose()
    if ($script:launcher) {
        if ($script:launch -and -not $script:worker) {
            try { $script:worker = ($script:launcher.EndInvoke($script:launch))[0] } catch {}
        }
        $script:launcher.Dispose()
    }
    if ($script:worker) {
        if (-not $script:worker.HasExited) { $script:worker.Kill() }
        $script:worker.Dispose()
    }
    $form.Dispose()
}
