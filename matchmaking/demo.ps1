$ErrorActionPreference = 'Stop'
$api = 'http://127.0.0.1:8091/api'
$queue = Invoke-RestMethod "$api/queue"
if ($queue.Count -gt 0) { throw 'Use a local instance with an empty queue for this demo.' }

$players = 1..10 | ForEach-Object { Invoke-RestMethod -Method Post "$api/players" }
$tickets = @()
try {
    foreach ($player in $players) {
        $body = ConvertTo-Json -InputObject @(@{ id = $player.id; ping = 40 })
        $tickets += Invoke-RestMethod -Method Post "$api/queue" -ContentType 'application/json' -Body $body
    }
    Write-Output 'Waiting for automatic matchmaking...'
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    do {
        Start-Sleep -Milliseconds 250
        $id = (Invoke-RestMethod "$api/players/$($players[0].id)").activeGame
    } until ($id -or [DateTime]::UtcNow -ge $deadline)
    if (!$id) { throw 'No match within 30 seconds. Check /api/worker and the server logs.' }
    $game = Invoke-RestMethod "$api/matches/$id"
    $a = $game.teams.a.members.id
    $b = $game.teams.b.members.id
    Write-Output "Match $id"
    Write-Output "A  $a"
    Write-Output "B  $b"
    if (Compare-Object ($players.id | Sort-Object) (($a + $b) | Sort-Object)) {
        throw 'Unexpected players in match. Review it in Swagger before submitting a winner.'
    }
    $result = Invoke-RestMethod -Method Put "$api/matches/$id/result?winner=A"
    Write-Output "Winner $($result.winner)"
    foreach ($player in $players) {
        $after = Invoke-RestMethod "$api/players/$($player.id)"
        [pscustomobject]@{
            Player = $player.id
            Team = if ($a -contains $player.id) { 'A' } else { 'B' }
            Before = $player.rating.mean
            After = [math]::Round($after.rating.mean, 2)
        }
    }
} finally {
    foreach ($ticket in $tickets) {
        Invoke-RestMethod -Method Delete "$api/queue/$($ticket.id)" | Out-Null
    }
}
