using System;
using System.Collections.Generic;
using System.Threading.Tasks;
public class Info { public string Id { get; set; } }
public class Request : IDisposable {
 public Info DeviceInformation { get; set; }
 public bool Closed;
 public void Dispose() { Closed = true; }
}
public class Args {
 public Request Request;
 public bool Valid = true;
 public Request GetConnectionRequest() { if (!Valid) throw new Exception("callback already returned"); return Request; }
}
public class Listener {
 public event Action<Listener, Args> ConnectionRequested;
 public void Raise(Args args) { if (ConnectionRequested != null) ConnectionRequested(this,args); args.Valid=false; }
}
public class Device : IDisposable {
 public string ConnectionStatus { get; set; }
 public bool Closed;
 public static Dictionary<string, TaskCompletionSource<Device>> Pending = new Dictionary<string, TaskCompletionSource<Device>>();
 public static Task<Device> FromIdAsync(string id) { var t = new TaskCompletionSource<Device>(); Pending.Add(id,t); return t.Task; }
 public void Dispose() { Closed=true; }
}
public class Tests {
 static void Check(bool condition, string message) { if (!condition) throw new Exception(message); }
 static Args Peer(string id) { return new Args { Request = new Request { DeviceInformation = new Info { Id=id } } }; }
 static Device Accept(PhoneCamSessionKeeper keeper, string id) {
  keeper.Poll(); var device = new Device { ConnectionStatus="Connected" }; Device.Pending[id].SetResult(device); keeper.Poll(); return device;
 }
 public static void Main() {
  var listener = new Listener(); var keeper = new PhoneCamSessionKeeper(listener, typeof(Listener), typeof(Device));
  var one = Peer("one"); listener.Raise(one); var first = Accept(keeper,"one");
  Check(keeper.ConnectedCount==1 && !one.Request.Closed && !first.Closed,"accepted network session must stay retained after callback");
  GC.Collect(); GC.WaitForPendingFinalizers(); keeper.Poll();
  Check(!first.Closed && keeper.ConnectedCount==1,"idle peer must not be disposed by GC/polling");
  var two=Peer("two"); listener.Raise(two); var second=Accept(keeper,"two");
  first.ConnectionStatus="Disconnected"; keeper.Poll();
  Check(first.Closed && one.Request.Closed && !second.Closed && keeper.ConnectedCount==1,"one peer loss must preserve the other peer");
  var failed=Peer("failed"); listener.Raise(failed); keeper.Poll(); Device.Pending["failed"].SetException(new Exception("test refusal")); keeper.Poll();
  Check(failed.Request.Closed && keeper.LastError.Contains("test refusal") && !second.Closed,"failed acceptance must report reason and preserve existing sessions");
  var late=Peer("late"); listener.Raise(late); keeper.Poll();
  var queued=Peer("queued"); listener.Raise(queued);
  keeper.Dispose(); keeper.Dispose();
  Check(second.Closed && two.Request.Closed && late.Request.Closed && queued.Request.Closed,"host close releases accepted, pending and queued requests");
  var lateDevice=new Device { ConnectionStatus="Connected" }; Device.Pending["late"].SetResult(lateDevice);
  System.Threading.Thread.Sleep(100);
  Check(lateDevice.Closed,"late async acceptance after Stop must be closed");
  var ignored=Peer("ignored");listener.Raise(ignored);keeper.Poll();
  Check(!Device.Pending.ContainsKey("ignored"),"host close removes event subscription");
  Console.WriteLine("Session keeper lifecycle checks passed (7 scenarios)");
 }
}
