// Windows Script Host. Ask Windows for the profile and gateway on this adapter.
// Input is a heartbeat from the receiver. EOF means the receiver exited.
var wmi = GetObject("winmgmts:\\\\.\\root\\StandardCimv2");
var args = WScript.Arguments;
var adapter = args.Item(0), network = args.Item(1), gateway = args.Item(2), router = args.Item(3);
function isHome() {
    var profiles = new Enumerator(wmi.ExecQuery("SELECT * FROM MSFT_NetConnectionProfile"));
    for (; !profiles.atEnd(); profiles.moveNext()) {
        var profile = profiles.item();
        if (profile.InterfaceAlias != adapter || profile.Name != network || profile.NetworkCategory != 1) continue;
        var query = "SELECT * FROM MSFT_NetNeighbor WHERE InterfaceIndex=" + Number(profile.InterfaceIndex);
        var entries = new Enumerator(wmi.ExecQuery(query));
        for (; !entries.atEnd(); entries.moveNext()) {
            var gw = entries.item();
            if (gw.IPAddress == gateway && gw.LinkLayerAddress == router && gw.State >= 2) return true;
        }
    }
    return false;
}
while (!WScript.StdIn.AtEndOfStream) {
    WScript.StdIn.ReadLine();
    try { WScript.StdOut.WriteLine(isHome() ? "home" : "away"); }
    catch (err) { WScript.StdOut.WriteLine("away"); }
}
