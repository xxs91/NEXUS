package main

import (
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

type Request struct {
	UserID string `json:"user_id"`
	DeviceID string `json:"device_id"`
	PublicKey string `json:"public_key"`
}
type Peer struct {
	UserID string `json:"user_id"`
	DeviceID string `json:"device_id"`
	PublicKey string `json:"public_key"`
	IP string `json:"ip"`
}
type State struct { Peers map[string]Peer `json:"peers"` }
type Server struct {
	mu sync.Mutex
	secret, iface, statePath, endpoint, serverPublicKey string
	state State
}
func env(k, d string) string { if v:=os.Getenv(k); v!="" { return v }; return d }
func run(args ...string) error {
	cmd:=exec.Command(args[0],args[1:]...)
	out,err:=cmd.CombinedOutput()
	if err!=nil { return fmt.Errorf("%s: %w",strings.TrimSpace(string(out)),err) }
	return nil
}
func validKey(s string) bool {
	b,err:=net.LookupIP("localhost"); _=b; _=err
	// WireGuard public keys are canonical 32-byte base64 strings.
	return len(s)==44 && strings.HasSuffix(s,"=")
}
func loadState(path string) (State,error) {
	s:=State{Peers:map[string]Peer{}}
	b,err:=os.ReadFile(path)
	if errors.Is(err,os.ErrNotExist) { return s,nil }; if err!=nil{return s,err}
	if err=json.Unmarshal(b,&s);err!=nil{return s,err}; if s.Peers==nil{s.Peers=map[string]Peer{}}
	return s,nil
}
func (s *Server) save() error {
	b,err:=json.MarshalIndent(s.state,"","  "); if err!=nil{return err}
	tmp:=s.statePath+".tmp"; if err=os.WriteFile(tmp,b,0600);err!=nil{return err}
	return os.Rename(tmp,s.statePath)
}
func (s *Server) allocated(ip string) bool {
	for _,p:=range s.state.Peers { if p.IP==ip{return true} }; return false
}
func (s *Server) allocate() (string,error) {
	for n:=10;n<250;n++ { ip:=fmt.Sprintf("10.66.66.%d",n); if !s.allocated(ip) { return ip,nil } }
	return "",errors.New("address_pool_exhausted")
}
func (s *Server) handler(w http.ResponseWriter,r *http.Request) {
	w.Header().Set("Content-Type","application/json")
	if r.Method!="POST" { http.Error(w,`{"error":"method_not_allowed"}`,405);return }
	auth:=strings.TrimPrefix(r.Header.Get("Authorization"),"Bearer ")
	if auth==r.Header.Get("Authorization") || len(auth)!=len(s.secret) || subtle.ConstantTimeCompare([]byte(auth),[]byte(s.secret))!=1 {
		http.Error(w,`{"error":"unauthorized"}`,401);return
	}
	var q Request
	r.Body=http.MaxBytesReader(w,r.Body,8192)
	if err:=json.NewDecoder(r.Body).Decode(&q);err!=nil { http.Error(w,`{"error":"invalid_json"}`,400);return }
	if len(q.UserID)<30 || len(q.DeviceID)<16 || len(q.DeviceID)>100 || !validKey(q.PublicKey) {
		http.Error(w,`{"error":"invalid_request"}`,400);return
	}
	s.mu.Lock(); defer s.mu.Unlock()
	old,exists:=s.state.Peers[q.UserID]
	ip:=old.IP
	if !exists { var err error; ip,err=s.allocate(); if err!=nil { http.Error(w,`{"error":"address_pool_exhausted"}`,503);return } }
	// Replace this user's previous key only after the new peer is accepted by WireGuard.
	if err:=run("wg","set",s.iface,"peer",q.PublicKey,"allowed-ips",ip+"/32");err!=nil {
		log.Printf("wg add peer failed: %v",err);http.Error(w,`{"error":"wireguard_update_failed"}`,500);return
	}
	if exists && old.PublicKey!=q.PublicKey {
		if err:=run("wg","set",s.iface,"peer",old.PublicKey,"remove");err!=nil {
			_ = run("wg","set",s.iface,"peer",q.PublicKey,"remove")
			log.Printf("wg old peer removal failed: %v",err);http.Error(w,`{"error":"wireguard_replace_failed"}`,500);return
		}
	}
	s.state.Peers[q.UserID]=Peer{UserID:q.UserID,DeviceID:q.DeviceID,PublicKey:q.PublicKey,IP:ip}
	if err:=s.save();err!=nil { log.Printf("state save failed: %v",err);http.Error(w,`{"error":"state_persist_failed"}`,500);return }
	if err:=run("wg-quick","save",s.iface);err!=nil { log.Printf("wg config save failed: %v",err);http.Error(w,`{"error":"wireguard_persist_failed"}`,500);return }
	_ = os.Chmod("/etc/wireguard/"+s.iface+".conf",0600)
	writeJSON(w,map[string]any{"endpoint":s.endpoint,"server_public_key":s.serverPublicKey,"assigned_address":ip+"/32","dns":"1.1.1.1"})
}
func writeJSON(w http.ResponseWriter,v any){w.WriteHeader(200);_ = json.NewEncoder(w).Encode(v)}
func main() {
	statePath:=env("NEXUS_STATE_PATH","/var/lib/nexus-control/peers.json")
	if err:=os.MkdirAll(filepath.Dir(statePath),0700);err!=nil{log.Fatal(err)}
	state,err:=loadState(statePath);if err!=nil{log.Fatal(err)}
	pub,err:=os.ReadFile(env("WG_SERVER_PUBLIC_KEY_FILE","/etc/wireguard/server_public.key"));if err!=nil{log.Fatal(err)}
	secret:=os.Getenv("NEXUS_CONTROL_SECRET");if len(secret)<32{log.Fatal("NEXUS_CONTROL_SECRET must be at least 32 characters")}
	s:=&Server{secret:secret,iface:env("WG_INTERFACE","wg0"),statePath:statePath,endpoint:env("WG_ENDPOINT","47.238.166.225:51820"),serverPublicKey:strings.TrimSpace(string(pub)),state:state}
	mux:=http.NewServeMux();mux.HandleFunc("/v1/peer/upsert",s.handler);mux.HandleFunc("/health",func(w http.ResponseWriter,r *http.Request){writeJSON(w,map[string]string{"status":"ok"})})
	srv:=&http.Server{Addr:"127.0.0.1:8080",Handler:mux,ReadHeaderTimeout:5*time.Second}
	log.Printf("NEXUS control API listening on %s",srv.Addr);log.Fatal(srv.ListenAndServe())
}
