#ifndef HARPY_WIN_PCAP_WRAPPER_H
#define HARPY_WIN_PCAP_WRAPPER_H

#ifdef _WIN32

#include <cstdint>
#include <string>
#include <vector>

struct harpy_pcap_t;

struct WinAdapterInfo {
    std::string friendly_name;   // e.g. "Wi-Fi"
    std::string description;     // e.g. "Intel(R) Wi-Fi 6 AX201"
    std::string adapter_guid;    // e.g. "{XXXXXXXX-...}"
    std::string npcap_name;      // e.g. "\Device\NPF_{XXXXXXXX-...}"
    std::string ip_address;      // e.g. "192.168.1.50"
    uint8_t mac[6];
    bool has_ip = false;
    bool has_mac = false;
};

// Load wpcap.dll dynamically from Npcap installation directory or PATH
bool win_pcap_load_library();

// List available Ethernet/Wi-Fi adapters on Windows
std::vector<WinAdapterInfo> win_list_adapters();

// Resolve user-provided interface (friendly name, IP, description, or NPF device name)
bool win_resolve_adapter(const char* iface_query, WinAdapterInfo* out_info);

// Open Npcap handle for L2 capture and injection
harpy_pcap_t* win_pcap_open(const char* iface_query, const char* bpf_filter, int timeout_ms, std::string* err_out = nullptr);

// Send a raw Ethernet frame via Npcap
bool win_pcap_send(harpy_pcap_t* handle, const uint8_t* packet, int len);

// Receive next packet (returns 1 on packet, 0 on timeout, -1 on error)
int win_pcap_next(harpy_pcap_t* handle, const uint8_t** data_out, int* len_out);

// Close Npcap handle
void win_pcap_close(harpy_pcap_t* handle);

#endif // _WIN32
#endif // HARPY_WIN_PCAP_WRAPPER_H
