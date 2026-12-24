param(
    [Parameter(Mandatory = $true)][string]$StateFile,
    [Parameter(Mandatory = $true)][string]$StopFile,
    [Parameter(Mandatory = $true)][int]$ParentProcessId
)

$ErrorActionPreference = 'Stop'

function Write-PhoneCamState {
    param(
        [string]$Status,
        [string]$Supported,
        [string]$Ssid = '',
        [string]$Passphrase = '',
        [string]$Message = ''
    )
    $temporary = "$StateFile.tmp"
    @(
        "status=$Status"
        "supported=$Supported"
        "ssid=$Ssid"
        "passphrase=$Passphrase"
        "message=$($Message -replace '[\r\n=]', ' ')"
    ) | Set-Content -LiteralPath $temporary -Encoding UTF8
    Move-Item -LiteralPath $temporary -Destination $StateFile -Force
}

function New-SecureText {
    param([int]$Length)
    $alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
    $bytes = New-Object byte[] $Length
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
    } finally {
        $generator.Dispose()
    }
    -join ($bytes | ForEach-Object { $alphabet[$_ % $alphabet.Length] })
}

# Windows PowerShell's Register-ObjectEvent cannot marshal WinRT events.
# Use CLR typed delegates for callbacks and accept peers on this main thread.

$publisher = $null
$sessionKeeper = $null
$hostingStarted = $false
try {
    Remove-Item -LiteralPath $StopFile -Force -ErrorAction SilentlyContinue
    Write-PhoneCamState -Status 'checking' -Supported 'unknown' `
        -Message 'Checking PC-hosted Wi-Fi Direct support...'

    try {
        $connectivityType = [Windows.Networking.Connectivity.NetworkInformation,Windows.Networking.Connectivity,ContentType=WindowsRuntime]
        $tetheringType = [Windows.Networking.NetworkOperators.NetworkOperatorTetheringManager,Windows.Networking.NetworkOperators,ContentType=WindowsRuntime]
        $profile = $connectivityType::GetInternetConnectionProfile()
        if ($null -ne $profile) {
            $tethering = $tetheringType::CreateFromConnectionProfile($profile)
            if ($null -ne $tethering -and
                $tethering.TetheringOperationalState.ToString() -eq 'On') {
                Write-PhoneCamState -Status 'hotspot' -Supported 'unknown' `
                    -Message 'Windows Mobile Hotspot is enabled. Turn it off before creating a Wi-Fi Direct group.'
                exit 3
            }
        }
    } catch {
        # Tethering state is an optional preflight. Publisher.Start below is the
        # authoritative capability check on every supported Windows release.
    }

    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    Add-Type -TypeDefinition @'
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Reflection;
using System.Threading.Tasks;

// BCL-only adapter: PowerShell never runs a scriptblock on a WinRT callback
// thread. Typed delegates and accepted WiFiDirectDevice objects are kept alive
// until the peer disconnects or the host is explicitly closed.
public sealed class PhoneCamSessionKeeper : IDisposable
{
    private sealed class Subscription : IDisposable
    {
        private readonly object source;
        private readonly MethodInfo remove;
        private readonly Delegate handler;
        private readonly object token;
        public Subscription(object source, Type type, string eventName, object target, string method)
        {
            this.source = source;
            EventInfo info = type.GetEvent(eventName);
            if (info == null) throw new InvalidOperationException("Missing WinRT event: " + eventName);
            handler = Delegate.CreateDelegate(info.EventHandlerType, target, target.GetType().GetMethod(method));
            token = info.GetAddMethod().Invoke(source, new object[] { handler });
            remove = info.GetRemoveMethod();
        }
        public void Dispose()
        {
            // WinRT remove takes an EventRegistrationToken. CLR test events
            // take the handler itself. Avoid EventInfo.AddEventHandler, which
            // cannot subscribe to WinRT token-based events.
            try { remove.Invoke(source, new object[] { token ?? (object)handler }); } catch { }
        }
    }
    private sealed class Pending
    {
        public object Request;
        public Task Task;
    }
    private sealed class Peer
    {
        public object Request;
        public object Device;
    }
    private readonly Type argsType;
    private readonly Type deviceType;
    private readonly MethodInfo getRequest;
    private readonly object eventGate = new object();
    private Type publisherArgsType;
    private readonly ConcurrentQueue<object> requests = new ConcurrentQueue<object>();
    private readonly List<Pending> pending = new List<Pending>();
    private readonly List<Peer> peers = new List<Peer>();
    private readonly Subscription connections;
    private Subscription publisher;
    private volatile bool closed;
    public string LastError { get; private set; }
    public string PublisherError { get; private set; }
    public int ConnectedCount { get { return peers.Count; } }

    public PhoneCamSessionKeeper(object listener, Type listenerType, Type deviceType)
    {
        this.deviceType = deviceType;
        argsType = listenerType.GetEvent("ConnectionRequested").EventHandlerType.GetGenericArguments()[1];
        getRequest = argsType.GetMethod("GetConnectionRequest");
        connections = new Subscription(listener, listenerType, "ConnectionRequested", this, "OnConnectionRequested");
    }
    public void WatchPublisher(object source, Type type)
    {
        publisherArgsType = type.GetEvent("StatusChanged").EventHandlerType.GetGenericArguments()[1];
        publisher = new Subscription(source, type, "StatusChanged", this, "OnPublisherChanged");
    }
    public void OnConnectionRequested(object sender, object args)
    {
        try {
            object request = getRequest.Invoke(args, null);
            lock (eventGate) {
                if (closed) Close(request); else requests.Enqueue(request);
            }
        } catch (Exception error) { Error(error); }
    }
    public void OnPublisherChanged(object sender, object args)
    {
        try
        {
            object error = publisherArgsType.GetProperty("Error").GetValue(args, null);
            PublisherError = error == null ? "" : error.ToString();
        }
        catch { PublisherError = "Windows changed the Wi-Fi Direct publisher state"; }
    }
    private static Task AsTask(object operation, Type resultType)
    {
        Task task = operation as Task; // deterministic tests without WinRT
        if (task != null) return task;
        Type extensions = Type.GetType("System.WindowsRuntimeSystemExtensions, System.Runtime.WindowsRuntime", true);
        foreach (MethodInfo method in extensions.GetMethods())
        {
            if (method.Name != "AsTask" || !method.IsGenericMethodDefinition || method.GetParameters().Length != 1) continue;
            Type parameter = method.GetParameters()[0].ParameterType;
            if (!parameter.IsGenericType || parameter.GetGenericTypeDefinition().Name != "IAsyncOperation`1") continue;
            return (Task)method.MakeGenericMethod(resultType).Invoke(null, new object[] { operation });
        }
        throw new InvalidOperationException("Windows Runtime async adapter is unavailable");
    }
    private void Error(Exception error)
    {
        while (error.InnerException != null) error = error.InnerException;
        LastError = error.Message + " (0x" + error.HResult.ToString("X8") + ")";
    }
    private static void Close(object value)
    {
        IDisposable disposable = value as IDisposable;
        if (disposable != null) { try { disposable.Dispose(); } catch { } }
    }
    // Called on the host's main thread: FromIdAsync must not be invoked from
    // PowerShell's background event queue or an arbitrary script runspace.
    public void Poll()
    {
        if (closed) return;
        object args;
        while (requests.TryDequeue(out args))
        {
            object request = null;
            try
            {
                request = args;
                PropertyInfo getInfo = getRequest.ReturnType.GetProperty("DeviceInformation");
                object info = getInfo.GetValue(request, null);
                string id = (string)getInfo.PropertyType.GetProperty("Id").GetValue(info, null);
                MethodInfo factory = deviceType.GetMethod("FromIdAsync", new Type[] { typeof(string) });
                object operation = factory.Invoke(null, new object[] { id });
                pending.Add(new Pending { Request = request, Task = AsTask(operation, deviceType) });
            }
            catch (Exception error) { Error(error); Close(request); }
        }
        for (int i = pending.Count - 1; i >= 0; --i)
        {
            Pending item = pending[i];
            if (!item.Task.IsCompleted) continue;
            pending.RemoveAt(i);
            try
            {
                if (item.Task.IsFaulted) throw item.Task.Exception;
                if (item.Task.IsCanceled) throw new OperationCanceledException("Wi-Fi Direct connection was cancelled");
                object device = item.Task.GetType().GetProperty("Result").GetValue(item.Task, null);
                if (device == null) throw new InvalidOperationException("Windows did not accept the Wi-Fi Direct peer");
                peers.Add(new Peer { Request = item.Request, Device = device });
                LastError = "";
            }
            catch (Exception error) { Error(error); Close(item.Request); }
        }
        for (int i = peers.Count - 1; i >= 0; --i)
        {
            Peer peer = peers[i];
            try
            {
                object status = deviceType.GetProperty("ConnectionStatus").GetValue(peer.Device, null);
                if (status.ToString() != "Disconnected") continue;
            }
            catch (Exception error) { Error(error); }
            peers.RemoveAt(i);
            Close(peer.Device); Close(peer.Request);
        }
    }
    public void Dispose()
    {
        lock (eventGate) {
            if (closed) return;
            closed = true;
        }
        connections.Dispose();
        if (publisher != null) publisher.Dispose();
        foreach (Pending item in pending) {
            Close(item.Request);
            item.Task.ContinueWith(task => {
                try {
                    if (task.Status == TaskStatus.RanToCompletion)
                        Close(task.GetType().GetProperty("Result").GetValue(task, null));
                    else { AggregateException observed = task.Exception; }
                } catch { }
            });
        }
        pending.Clear();
        foreach (Peer peer in peers) { Close(peer.Device); Close(peer.Request); }
        peers.Clear();
        object args;
        while (requests.TryDequeue(out args))
        {
            Close(args);
        }
    }
}

'@

    $publisherType = [Windows.Devices.WiFiDirect.WiFiDirectAdvertisementPublisher,Windows.Devices.WiFiDirect,ContentType=WindowsRuntime]
    $publisher = [Activator]::CreateInstance($publisherType)
    $listenerType = [Windows.Devices.WiFiDirect.WiFiDirectConnectionListener,Windows.Devices.WiFiDirect,ContentType=WindowsRuntime]
    $deviceType = [Windows.Devices.WiFiDirect.WiFiDirectDevice,Windows.Devices.WiFiDirect,ContentType=WindowsRuntime]
    $listener = [Activator]::CreateInstance($listenerType)
    $sessionKeeper = New-Object PhoneCamSessionKeeper($listener, $listenerType, $deviceType)
    $sessionKeeper.WatchPublisher($publisher, $publisherType)
    $ssid = "DIRECT-$(New-SecureText 2)-PhoneCam-PC"
    $passphrase = New-SecureText 12
    $publisher.Advertisement.IsAutonomousGroupOwnerEnabled = $true
    $publisher.Advertisement.LegacySettings.IsEnabled = $true
    $publisher.Advertisement.LegacySettings.Ssid = $ssid
    $publisher.Advertisement.LegacySettings.Passphrase.Password = $passphrase
    $publisher.Start()

    # Register-ObjectEvent cannot subscribe to this WinRT event on some
    # supported Windows/PowerShell combinations. The publisher exposes its
    # current state directly, so bounded polling is both compatible and keeps
    # this helper independent of PowerShell's WinRT event adapter.
    $deadline = [DateTime]::UtcNow.AddSeconds(12)
    do {
        Start-Sleep -Milliseconds 200
        $publisherStatus = $publisher.Status.ToString()
    } while ($publisherStatus -notin @('Started', 'Aborted') -and
        [DateTime]::UtcNow -lt $deadline)

    if ($publisherStatus -ne 'Started') {
        Write-PhoneCamState -Status 'unsupported' -Supported 'false' `
            -Message 'This Wi-Fi adapter or driver could not start a PC-hosted Wi-Fi Direct group. Make sure Wi-Fi is on and no other Wi-Fi Direct session is active.'
        exit 2
    }

    $hostingStarted = $true
    Write-PhoneCamState -Status 'started' -Supported 'true' -Ssid $ssid `
        -Passphrase $passphrase -Message 'PC-hosted Wi-Fi Direct is ready. Scan the QR code on Android.'
    $lastMessage = ''
    while (-not (Test-Path -LiteralPath $StopFile)) {
        $sessionKeeper.Poll()
        $currentStatus = $publisher.Status.ToString()
        if ($currentStatus -ne 'Started') {
            throw "Windows stopped the Wi-Fi Direct group: $currentStatus $($sessionKeeper.PublisherError)"
        }
        $message = "PC-hosted Wi-Fi Direct is ready. Connected Wi-Fi peers: $($sessionKeeper.ConnectedCount)."
        if ($sessionKeeper.LastError) { $message += " Last peer connection error: $($sessionKeeper.LastError)" }
        if ($message -ne $lastMessage) {
            Write-PhoneCamState -Status 'started' -Supported 'true' -Ssid $ssid -Passphrase $passphrase -Message $message
            $lastMessage = $message
        }
        if ($null -eq (Get-Process -Id $ParentProcessId -ErrorAction SilentlyContinue)) {
            break
        }
        Start-Sleep -Milliseconds 200
    }
    Write-PhoneCamState -Status 'stopped' -Supported 'true' `
        -Message 'PC-hosted Wi-Fi Direct stopped.'
} catch {
    $supported = if ($hostingStarted) { 'true' } else { 'unknown' }
    Write-PhoneCamState -Status 'failed' -Supported $supported `
        -Message "PC-hosted Wi-Fi Direct failed: $($_.Exception.Message)"
    exit 1
} finally {
    if ($null -ne $sessionKeeper) { $sessionKeeper.Dispose() }
    if ($null -ne $publisher) {
        try { $publisher.Stop() } catch { }
    }
}
