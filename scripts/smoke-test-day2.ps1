# Day 2 Live End-to-End Smoke Test (run AFTER starting CourseAiAgentApplication in IDEA)
$base = "http://localhost:8080"

Write-Host "`n=== 1. Grounded Q&A (Chinese query -> English SYE5006 slides with citations) ===" -ForegroundColor Cyan
$qaBody = @{
    sessionId  = "demo-stu-1"
    courseCode = "SYE5006"
    message    = "什么是牛鞭效应（Bullwhip Effect）？课件里提到哪些缓解措施？"
    problemId  = ""
} | ConvertTo-Json -Depth 3
$qaRes = Invoke-RestMethod -Uri "$base/api/v1/assistant/chat" -Method Post -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($qaBody))
Write-Host ("Route: {0} | Latency: {1}ms" -f $qaRes.route, $qaRes.latencyMs)
Write-Host $qaRes.response
Write-Host ("Citations: " + (($qaRes.citations | ForEach-Object { "$($_.fileName)·P$($_.pageNo)" }) -join ", "))

Write-Host "`n=== 2. Generate SYE5006 Short-Answer Question ===" -ForegroundColor Cyan
$quizBody = @{
    sessionId  = "demo-stu-1"
    courseCode = "SYE5006"
    message    = "给我出一道关于报童模型（Newsvendor）的简答题"
    problemId  = ""
    quizType   = "SHORT_ANSWER"
} | ConvertTo-Json -Depth 3
$quizRes = Invoke-RestMethod -Uri "$base/api/v1/assistant/chat" -Method Post -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($quizBody))
$pidSa = $quizRes.problem.problemId
Write-Host ("Generated problemId={0} | type={1} | citation={2}" -f $pidSa, $quizRes.problem.questionType, $quizRes.problem.citation)
Write-Host $quizRes.problem.questionText

Write-Host "`n=== 3. Submit Short-Answer via Fast-Path (Rubric-Based LLM-as-a-Judge) ===" -ForegroundColor Cyan
$subBody = @{
    sessionId  = "demo-stu-1"
    courseCode = "SYE5006"
    message    = "报童模型用于易腐或季节性商品的一次性订货决策，通过临界比率 Critical Ratio 平衡缺货成本和超储成本。"
    problemId  = $pidSa
} | ConvertTo-Json -Depth 3
$subRes = Invoke-RestMethod -Uri "$base/api/v1/assistant/chat" -Method Post -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($subBody))
Write-Host ("Score: {0} | Pass: {1} | Attempts: {2} | Latency: {3}ms" -f $subRes.grading.score, $subRes.grading.correct, $subRes.grading.answerTimes, $subRes.latencyMs)
Write-Host ("Matched: " + ($subRes.grading.matchedPoints -join " ; "))
Write-Host ("Missing: " + ($subRes.grading.missingPoints -join " ; "))
Write-Host ("Feedback: " + $subRes.response)
