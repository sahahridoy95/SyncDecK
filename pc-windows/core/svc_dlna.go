package core

import (
	"encoding/base64"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

// A small DLNA / UPnP media server, so the built-in media apps of Samsung, LG, Sony and other TVs
// (and VLC, Kodi) can see the shared videos, music and photos without any app installed.
type dlnaServer struct {
	v     vfs
	name  string
	uuid  string
	srv   *http.Server
	port  int
	quit  chan struct{}
	ssdp  *net.UDPConn
	paths map[string]bool
}

const dlnaPort = 45461

var mediaTypes = map[string]string{
	".mp4": "video/mp4", ".mkv": "video/x-matroska", ".avi": "video/x-msvideo", ".mov": "video/quicktime", ".webm": "video/webm",
	".ts": "video/mp2t", ".m4v": "video/mp4", ".wmv": "video/x-ms-wmv", ".flv": "video/x-flv", ".3gp": "video/3gpp", ".mpg": "video/mpeg",
	".mp3": "audio/mpeg", ".flac": "audio/flac", ".wav": "audio/wav", ".m4a": "audio/mp4", ".aac": "audio/aac", ".ogg": "audio/ogg", ".opus": "audio/ogg",
	".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".gif": "image/gif", ".bmp": "image/bmp", ".webp": "image/webp",
}

func newDLNA(v vfs, name, id string) (*dlnaServer, error) {
	ln, err := net.Listen("tcp", fmt.Sprintf(":%d", dlnaPort))
	if err != nil {
		return nil, err
	}
	d := &dlnaServer{v: v, name: name, uuid: "uuid:" + id, port: dlnaPort, quit: make(chan struct{})}
	mux := http.NewServeMux()
	mux.HandleFunc("/desc.xml", d.desc)
	mux.HandleFunc("/cds.xml", func(w http.ResponseWriter, r *http.Request) { xmlOut(w, cdsSCPD) })
	mux.HandleFunc("/cm.xml", func(w http.ResponseWriter, r *http.Request) { xmlOut(w, cmSCPD) })
	mux.HandleFunc("/cds/control", d.cdsControl)
	mux.HandleFunc("/cm/control", d.cmControl)
	mux.HandleFunc("/cds/event", d.event)
	mux.HandleFunc("/cm/event", d.event)
	mux.HandleFunc("/m/", d.media)
	d.srv = &http.Server{Handler: mux, ReadHeaderTimeout: 10 * time.Second}
	go d.srv.Serve(ln)
	go d.ssdpLoop()
	return d, nil
}

func (d *dlnaServer) stop() {
	close(d.quit)
	d.byebye()
	d.srv.Close()
	if d.ssdp != nil {
		d.ssdp.Close()
	}
}

func xmlOut(w http.ResponseWriter, s string) {
	w.Header().Set("Content-Type", `text/xml; charset="utf-8"`)
	_, _ = w.Write([]byte(s))
}

// ---- discovery (SSDP) ----

var ssdpAddr = &net.UDPAddr{IP: net.IPv4(239, 255, 255, 250), Port: 1900}

var ssdpTypes = []string{"upnp:rootdevice", "urn:schemas-upnp-org:device:MediaServer:1", "urn:schemas-upnp-org:service:ContentDirectory:1", "urn:schemas-upnp-org:service:ConnectionManager:1"}

func (d *dlnaServer) usn(t string) string {
	if t == "upnp:rootdevice" {
		return d.uuid + "::upnp:rootdevice"
	}
	return d.uuid + "::" + t
}

func (d *dlnaServer) location(ip net.IP) string {
	return fmt.Sprintf("http://%s:%d/desc.xml", ip, d.port)
}

func (d *dlnaServer) ssdpLoop() {
	c, err := net.ListenMulticastUDP("udp4", nil, ssdpAddr)
	if err != nil {
		return // TVs can still be pointed at the address by hand; the HTTP side works
	}
	d.ssdp = c
	d.notify("ssdp:alive")
	tk := time.NewTicker(30 * time.Second)
	defer tk.Stop()
	go func() {
		buf := make([]byte, 2048)
		for {
			n, from, err := c.ReadFromUDP(buf)
			if err != nil {
				return
			}
			msg := string(buf[:n])
			if !strings.HasPrefix(msg, "M-SEARCH") {
				continue
			}
			st := ""
			for _, l := range strings.Split(msg, "\r\n") {
				if strings.HasPrefix(strings.ToUpper(l), "ST:") {
					st = strings.TrimSpace(l[3:])
				}
			}
			for _, t := range ssdpTypes {
				if st == "ssdp:all" || st == t {
					d.reply(from, t)
				}
			}
		}
	}()
	for {
		select {
		case <-d.quit:
			return
		case <-tk.C:
			d.notify("ssdp:alive")
		}
	}
}

func (d *dlnaServer) reply(to *net.UDPAddr, t string) {
	c, err := net.DialUDP("udp4", nil, to)
	if err != nil {
		return
	}
	defer c.Close()
	ip := localIPFor(to.IP)
	fmt.Fprintf(c, "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\nLOCATION: %s\r\nSERVER: Windows/10 UPnP/1.0 SyncDecK/1\r\nST: %s\r\nUSN: %s\r\n\r\n", d.location(ip), t, d.usn(t))
}

func (d *dlnaServer) notify(nts string) {
	c, err := net.DialUDP("udp4", nil, ssdpAddr)
	if err != nil {
		return
	}
	defer c.Close()
	ip := localIP()
	for _, t := range ssdpTypes {
		fmt.Fprintf(c, "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: %s\r\nNT: %s\r\nNTS: %s\r\nSERVER: Windows/10 UPnP/1.0 SyncDecK/1\r\nUSN: %s\r\n\r\n", d.location(ip), t, nts, d.usn(t))
	}
}

func (d *dlnaServer) byebye() { d.notify("ssdp:byebye") }

// ---- description ----

func (d *dlnaServer) desc(w http.ResponseWriter, r *http.Request) {
	xmlOut(w, `<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><device>`+
		`<dlna:X_DLNADOC>DMS-1.50</dlna:X_DLNADOC><deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>`+
		`<friendlyName>`+xmlEsc(d.name)+` (SyncDecK)</friendlyName><manufacturer>SyncDecK</manufacturer><modelName>SyncDecK Media</modelName><UDN>`+d.uuid+`</UDN>`+
		`<serviceList><service><serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType><serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId><SCPDURL>/cds.xml</SCPDURL><controlURL>/cds/control</controlURL><eventSubURL>/cds/event</eventSubURL></service>`+
		`<service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType><serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId><SCPDURL>/cm.xml</SCPDURL><controlURL>/cm/control</controlURL><eventSubURL>/cm/event</eventSubURL></service></serviceList></device></root>`)
}

func (d *dlnaServer) event(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("SID", "uuid:"+randHex(8))
	w.Header().Set("TIMEOUT", "Second-1800")
	w.WriteHeader(200)
}

// ---- browsing ----

var reTag = func(name string) *regexp.Regexp {
	return regexp.MustCompile(`(?s)<` + name + `[^>]*>(.*?)</` + name + `>`)
}
var reObj, reFlag, reStart, reCount = reTag("ObjectID"), reTag("BrowseFlag"), reTag("StartingIndex"), reTag("RequestedCount")

func tagVal(re *regexp.Regexp, s string) string {
	if m := re.FindStringSubmatch(s); len(m) > 1 {
		return strings.TrimSpace(m[1])
	}
	return ""
}

func idOf(vp string) string {
	if vp == "/" {
		return "0"
	}
	return "p" + base64.RawURLEncoding.EncodeToString([]byte(vp))
}

func vpOf(id string) (string, bool) {
	if id == "0" {
		return "/", true
	}
	if !strings.HasPrefix(id, "p") {
		return "", false
	}
	b, err := base64.RawURLEncoding.DecodeString(id[1:])
	if err != nil {
		return "", false
	}
	return path.Clean("/" + string(b)), true
}

func classOf(mime string) string {
	switch {
	case strings.HasPrefix(mime, "video/"):
		return "object.item.videoItem"
	case strings.HasPrefix(mime, "audio/"):
		return "object.item.audioItem.musicTrack"
	default:
		return "object.item.imageItem.photo"
	}
}

type dEntry struct {
	vp   string
	name string
	dir  bool
	size int64
	mime string
	mod  time.Time
}

func (d *dlnaServer) children(vp string) []dEntry {
	real, top, err := d.v.resolve(vp)
	if err != nil {
		return nil
	}
	var out []dEntry
	if top {
		for _, r := range d.v.roots() {
			out = append(out, dEntry{vp: "/" + r.Name, name: r.Name, dir: true})
		}
		return out
	}
	ds, err := os.ReadDir(real)
	if err != nil {
		return nil
	}
	for _, e := range ds {
		if strings.HasPrefix(e.Name(), ".") {
			continue
		}
		st, err := e.Info()
		if err != nil {
			continue
		}
		p := path.Join(vp, e.Name())
		if e.IsDir() {
			out = append(out, dEntry{vp: p, name: e.Name(), dir: true, mod: st.ModTime()})
		} else if m, ok := mediaTypes[strings.ToLower(filepath.Ext(e.Name()))]; ok {
			out = append(out, dEntry{vp: p, name: e.Name(), size: st.Size(), mime: m, mod: st.ModTime()})
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].dir != out[j].dir {
			return out[i].dir
		}
		return strings.ToLower(out[i].name) < strings.ToLower(out[j].name)
	})
	return out
}

func (d *dlnaServer) didl(e dEntry, parent string, host string) string {
	if e.dir {
		return fmt.Sprintf(`<container id="%s" parentID="%s" restricted="1" searchable="0"><dc:title>%s</dc:title><upnp:class>object.container.storageFolder</upnp:class></container>`,
			idOf(e.vp), parent, xmlEsc(e.name))
	}
	segs := strings.Split(strings.TrimPrefix(e.vp, "/"), "/")
	for i, s := range segs {
		segs[i] = url.PathEscape(s)
	}
	u := fmt.Sprintf("http://%s/m/%s", host, strings.Join(segs, "/"))
	return fmt.Sprintf(`<item id="%s" parentID="%s" restricted="1"><dc:title>%s</dc:title><upnp:class>%s</upnp:class><res protocolInfo="http-get:*:%s:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000" size="%d">%s</res></item>`,
		idOf(e.vp), parent, xmlEsc(e.name), classOf(e.mime), e.mime, e.size, xmlEsc(u))
}

func soap(w http.ResponseWriter, action, ns, body string) {
	xmlOut(w, `<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:`+action+`Response xmlns:u="`+ns+`">`+body+`</u:`+action+`Response></s:Body></s:Envelope>`)
}

func soapFault(w http.ResponseWriter, code int, msg string) {
	w.Header().Set("Content-Type", `text/xml; charset="utf-8"`)
	w.WriteHeader(500)
	fmt.Fprintf(w, `<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>%d</errorCode><errorDescription>%s</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>`, code, msg)
}

const cdsNS = "urn:schemas-upnp-org:service:ContentDirectory:1"

func (d *dlnaServer) cdsControl(w http.ResponseWriter, r *http.Request) {
	raw, _ := io.ReadAll(io.LimitReader(r.Body, 1<<16))
	body := string(raw)
	act := r.Header.Get("SOAPAction")
	switch {
	case strings.Contains(act, "#Browse"):
		id := tagVal(reObj, body)
		vp, ok := vpOf(id)
		if !ok {
			soapFault(w, 701, "No such object")
			return
		}
		flag := tagVal(reFlag, body)
		start, _ := strconv.Atoi(tagVal(reStart, body))
		count, _ := strconv.Atoi(tagVal(reCount, body))
		host := r.Host
		var items []string
		total := 0
		if flag == "BrowseMetadata" {
			e := dEntry{vp: vp, name: path.Base(vp), dir: true}
			if vp == "/" {
				e.name = d.name
			}
			items = []string{d.didl(e, "-1", host)}
			total = 1
		} else {
			all := d.children(vp)
			total = len(all)
			if start > len(all) {
				start = len(all)
			}
			end := len(all)
			if count > 0 && start+count < end {
				end = start + count
			}
			for _, e := range all[start:end] {
				items = append(items, d.didl(e, id, host))
			}
		}
		res := `<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:dlna="urn:schemas-dlna-org:metadata-1-0/">` + strings.Join(items, "") + `</DIDL-Lite>`
		soap(w, "Browse", cdsNS, fmt.Sprintf("<Result>%s</Result><NumberReturned>%d</NumberReturned><TotalMatches>%d</TotalMatches><UpdateID>1</UpdateID>", xmlEsc(res), len(items), total))
	case strings.Contains(act, "#GetSystemUpdateID"):
		soap(w, "GetSystemUpdateID", cdsNS, "<Id>1</Id>")
	case strings.Contains(act, "#GetSearchCapabilities"):
		soap(w, "GetSearchCapabilities", cdsNS, "<SearchCaps></SearchCaps>")
	case strings.Contains(act, "#GetSortCapabilities"):
		soap(w, "GetSortCapabilities", cdsNS, "<SortCaps></SortCaps>")
	default:
		soapFault(w, 401, "Invalid action")
	}
}

func (d *dlnaServer) cmControl(w http.ResponseWriter, r *http.Request) {
	act := r.Header.Get("SOAPAction")
	ns := "urn:schemas-upnp-org:service:ConnectionManager:1"
	switch {
	case strings.Contains(act, "#GetProtocolInfo"):
		soap(w, "GetProtocolInfo", ns, "<Source>http-get:*:video/mp4:*,http-get:*:video/x-matroska:*,http-get:*:audio/mpeg:*,http-get:*:image/jpeg:*</Source><Sink></Sink>")
	case strings.Contains(act, "#GetCurrentConnectionIDs"):
		soap(w, "GetCurrentConnectionIDs", ns, "<ConnectionIDs>0</ConnectionIDs>")
	default:
		soapFault(w, 401, "Invalid action")
	}
}

func (d *dlnaServer) media(w http.ResponseWriter, r *http.Request) {
	vp := path.Clean("/" + strings.TrimPrefix(r.URL.Path, "/m/"))
	real, top, err := d.v.resolve(vp)
	if err != nil || top || isDir(real) {
		http.NotFound(w, r)
		return
	}
	mt, ok := mediaTypes[strings.ToLower(filepath.Ext(real))]
	if !ok {
		http.NotFound(w, r) // only media files are offered to TVs
		return
	}
	f, err := os.Open(real)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	st, _ := f.Stat()
	w.Header().Set("Content-Type", mt)
	w.Header().Set("transferMode.dlna.org", "Streaming")
	w.Header().Set("contentFeatures.dlna.org", "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
	w.Header().Set("Accept-Ranges", "bytes")
	defer HoldAwake()()
	http.ServeContent(w, r, filepath.Base(real), st.ModTime(), f)
}

const cdsSCPD = `<?xml version="1.0"?><scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>` +
	`<action><name>Browse</name><argumentList><argument><name>ObjectID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ObjectID</relatedStateVariable></argument><argument><name>BrowseFlag</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_BrowseFlag</relatedStateVariable></argument><argument><name>Filter</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Filter</relatedStateVariable></argument><argument><name>StartingIndex</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Index</relatedStateVariable></argument><argument><name>RequestedCount</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument><argument><name>SortCriteria</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SortCriteria</relatedStateVariable></argument><argument><name>Result</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Result</relatedStateVariable></argument><argument><name>NumberReturned</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument><argument><name>TotalMatches</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument><argument><name>UpdateID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_UpdateID</relatedStateVariable></argument></argumentList></action>` +
	`<action><name>GetSystemUpdateID</name><argumentList><argument><name>Id</name><direction>out</direction><relatedStateVariable>SystemUpdateID</relatedStateVariable></argument></argumentList></action>` +
	`<action><name>GetSearchCapabilities</name><argumentList><argument><name>SearchCaps</name><direction>out</direction><relatedStateVariable>SearchCapabilities</relatedStateVariable></argument></argumentList></action>` +
	`<action><name>GetSortCapabilities</name><argumentList><argument><name>SortCaps</name><direction>out</direction><relatedStateVariable>SortCapabilities</relatedStateVariable></argument></argumentList></action></actionList>` +
	`<serviceStateTable><stateVariable sendEvents="no"><name>A_ARG_TYPE_ObjectID</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_BrowseFlag</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_Filter</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_Index</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_Count</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_SortCriteria</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_Result</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="no"><name>A_ARG_TYPE_UpdateID</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents="yes"><name>SystemUpdateID</name><dataType>ui4</dataType></stateVariable><stateVariable sendEvents="no"><name>SearchCapabilities</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="no"><name>SortCapabilities</name><dataType>string</dataType></stateVariable></serviceStateTable></scpd>`

const cmSCPD = `<?xml version="1.0"?><scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>` +
	`<action><name>GetProtocolInfo</name><argumentList><argument><name>Source</name><direction>out</direction><relatedStateVariable>SourceProtocolInfo</relatedStateVariable></argument><argument><name>Sink</name><direction>out</direction><relatedStateVariable>SinkProtocolInfo</relatedStateVariable></argument></argumentList></action>` +
	`<action><name>GetCurrentConnectionIDs</name><argumentList><argument><name>ConnectionIDs</name><direction>out</direction><relatedStateVariable>CurrentConnectionIDs</relatedStateVariable></argument></argumentList></action></actionList>` +
	`<serviceStateTable><stateVariable sendEvents="yes"><name>SourceProtocolInfo</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="yes"><name>SinkProtocolInfo</name><dataType>string</dataType></stateVariable><stateVariable sendEvents="yes"><name>CurrentConnectionIDs</name><dataType>string</dataType></stateVariable></serviceStateTable></scpd>`
