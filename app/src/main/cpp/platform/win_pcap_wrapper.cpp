#ifdef _WIN32

#include "win_pcap_wrapper.h"
#include "platform_compat.h"
#include <iphlpapi.h>
#include <cstdio>
#include <cstring>
#include <algorithm>

#pragma comment(lib, "iphlpapi.lib")
#pragma comment(lib, "ws2_32.lib")

namespace {

// Minimal WinPcap/Npcap ABI definitions
typedef void pcap_if_t;
typedef void pcap_t_raw;

struct pcap_pkthdr_win {
    struct {
        long tv_sec;
        long tv_usec;
    } ts;
    uint32_t caplen;
    uint32_t len;
};

struct bpf_program_win {
    unsigned int bf_len;
    void* bf_insns;
};

typedef pcap_t_raw* (__cdecl *fn_pcap_open_live)(const char* device, int snaplen, int promisc, int to_ms, char* errbuf);
typedef void (__cdecl *fn_pcap_close)(pcap_t_raw* p);
typedef int (__cdecl *fn_pcap_sendpacket)(pcap_t_raw* p, const unsigned char* buf, int size);
typedef int (__cdecl *fn_pcap_next_ex)(pcap_t_raw* p, struct pcap_pkthdr_win** pkt_header, const unsigned char** pkt_data);
typedef int (__cdecl *fn_pcap_compile)(pcap_t_raw* p, struct bpf_program_win* fp, const char* str, int optimize, uint32_t netmask);
typedef int (__cdecl *fn_pcap_setfilter)(pcap_t_raw* p, struct bpf_program_win* fp);
typedef void (__cdecl *fn_pcap_freecode)(struct bpf_program_win* fp);
typedef char* (__cdecl *fn_pcap_geterr)(pcap_t_raw* p);

HMODULE g_wpcap_mod = nullptr;
fn_pcap_open_live p_pcap_open_live = nullptr;
fn_pcap_close p_pcap_close = nullptr;
fn_pcap_sendpacket p_pcap_sendpacket = nullptr;
fn_pcap_next_ex p_pcap_next_ex = nullptr;
fn_pcap_compile p_pcap_compile = nullptr;
fn_pcap_setfilter p_pcap_setfilter = nullptr;
fn_pcap_freecode p_pcap_freecode = nullptr;
fn_pcap_geterr p_pcap_geterr = nullptr;

std::string wide_to_utf8(const wchar_t* wstr) {
    if (!wstr) return "";
    int len = WideCharToMultiByte(CP_UTF8, 0, wstr, -1, nullptr, 0, nullptr, nullptr);
    if (len <= 0) return "";
    std::string out(len - 1, '\0');
    WideCharToMultiByte(CP_UTF8, 0, wstr, -1, &out[0], len, nullptr, nullptr);
    return out;
}

std::string to_lower_ascii(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return s;
}

} // namespace

struct harpy_pcap_t {
    pcap_t_raw* handle = nullptr;
};

bool win_pcap_load_library() {
    if (g_wpcap_mod) return true;

    DWORD last_err = 0;

    // Prefer Npcap's dedicated System32\Npcap directory using LOAD_WITH_ALTERED_SEARCH_PATH
    char sys_dir[MAX_PATH] = {0};
    if (GetSystemDirectoryA(sys_dir, MAX_PATH) > 0) {
        std::string npcap_dir = std::string(sys_dir) + "\\Npcap";
        std::string wpcap_path = npcap_dir + "\\wpcap.dll";
        SetDllDirectoryA(npcap_dir.c_str());
        g_wpcap_mod = LoadLibraryExA(wpcap_path.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        if (!g_wpcap_mod) {
            last_err = GetLastError();
        }
    }

    if (!g_wpcap_mod) {
        SetDllDirectoryA(nullptr);
        g_wpcap_mod = LoadLibraryA("wpcap.dll");
        if (!g_wpcap_mod) {
            last_err = GetLastError();
        }
    }

    if (!g_wpcap_mod) {
        HARPY_LOGE("WinPcap", "Failed to load wpcap.dll (error=%lu). Install Npcap from https://npcap.com/", last_err);
        return false;
    }

    p_pcap_open_live = reinterpret_cast<fn_pcap_open_live>(GetProcAddress(g_wpcap_mod, "pcap_open_live"));
    p_pcap_close = reinterpret_cast<fn_pcap_close>(GetProcAddress(g_wpcap_mod, "pcap_close"));
    p_pcap_sendpacket = reinterpret_cast<fn_pcap_sendpacket>(GetProcAddress(g_wpcap_mod, "pcap_sendpacket"));
    p_pcap_next_ex = reinterpret_cast<fn_pcap_next_ex>(GetProcAddress(g_wpcap_mod, "pcap_next_ex"));
    p_pcap_compile = reinterpret_cast<fn_pcap_compile>(GetProcAddress(g_wpcap_mod, "pcap_compile"));
    p_pcap_setfilter = reinterpret_cast<fn_pcap_setfilter>(GetProcAddress(g_wpcap_mod, "pcap_setfilter"));
    p_pcap_freecode = reinterpret_cast<fn_pcap_freecode>(GetProcAddress(g_wpcap_mod, "pcap_freecode"));
    p_pcap_geterr = reinterpret_cast<fn_pcap_geterr>(GetProcAddress(g_wpcap_mod, "pcap_geterr"));

    if (!p_pcap_open_live || !p_pcap_close || !p_pcap_sendpacket || !p_pcap_next_ex) {
        HARPY_LOGE("WinPcap", "wpcap.dll missing required pcap symbols");
        FreeLibrary(g_wpcap_mod);
        g_wpcap_mod = nullptr;
        return false;
    }

    return true;
}

std::vector<WinAdapterInfo> win_list_adapters() {
    std::vector<WinAdapterInfo> result;
    ULONG buf_len = 16384;
    std::vector<uint8_t> buf(buf_len);
    PIP_ADAPTER_ADDRESSES addrs = reinterpret_cast<PIP_ADAPTER_ADDRESSES>(buf.data());

    ULONG flags = GAA_FLAG_INCLUDE_PREFIX;
    ULONG ret = GetAdaptersAddresses(AF_INET, flags, nullptr, addrs, &buf_len);
    if (ret == ERROR_BUFFER_OVERFLOW) {
        buf.resize(buf_len);
        addrs = reinterpret_cast<PIP_ADAPTER_ADDRESSES>(buf.data());
        ret = GetAdaptersAddresses(AF_INET, flags, nullptr, addrs, &buf_len);
    }

    if (ret != NO_ERROR) {
        HARPY_LOGE("WinPcap", "GetAdaptersAddresses failed: %lu", ret);
        return result;
    }

    for (PIP_ADAPTER_ADDRESSES cur = addrs; cur != nullptr; cur = cur->Next) {
        if (cur->IfType == IF_TYPE_SOFTWARE_LOOPBACK) continue;

        WinAdapterInfo info;
        info.friendly_name = wide_to_utf8(cur->FriendlyName);
        info.description = wide_to_utf8(cur->Description);
        info.adapter_guid = cur->AdapterName ? cur->AdapterName : "";
        if (!info.adapter_guid.empty()) {
            info.npcap_name = "\\Device\\NPF_" + info.adapter_guid;
        }

        if (cur->PhysicalAddressLength == 6) {
            memcpy(info.mac, cur->PhysicalAddress, 6);
            info.has_mac = true;
        } else {
            memset(info.mac, 0, 6);
        }

        for (PIP_ADAPTER_UNICAST_ADDRESS ua = cur->FirstUnicastAddress; ua != nullptr; ua = ua->Next) {
            if (ua->Address.lpSockaddr && ua->Address.lpSockaddr->sa_family == AF_INET) {
                auto* sin = reinterpret_cast<struct sockaddr_in*>(ua->Address.lpSockaddr);
                char ip_buf[INET_ADDRSTRLEN] = {0};
                if (inet_ntop(AF_INET, &sin->sin_addr, ip_buf, sizeof(ip_buf))) {
                    info.ip_address = ip_buf;
                    info.has_ip = true;
                    break;
                }
            }
        }

        result.push_back(info);
    }

    return result;
}

bool win_resolve_adapter(const char* iface_query, WinAdapterInfo* out_info) {
    if (!iface_query || !out_info) return false;
    std::string q = to_lower_ascii(iface_query);
    auto adapters = win_list_adapters();

    // Exact match on friendly name, NPF path, GUID, or IP
    for (const auto& a : adapters) {
        if (to_lower_ascii(a.friendly_name) == q ||
            to_lower_ascii(a.npcap_name) == q ||
            to_lower_ascii(a.adapter_guid) == q ||
            (a.has_ip && a.ip_address == iface_query)) {
            *out_info = a;
            return true;
        }
    }

    // Substring match on friendly name or description
    for (const auto& a : adapters) {
        if (to_lower_ascii(a.friendly_name).find(q) != std::string::npos ||
            to_lower_ascii(a.description).find(q) != std::string::npos) {
            *out_info = a;
            return true;
        }
    }

    return false;
}

harpy_pcap_t* win_pcap_open(const char* iface_query, const char* bpf_filter, int timeout_ms, std::string* err_out) {
    if (!win_pcap_load_library()) {
        if (err_out) *err_out = "wpcap.dll (Npcap) not available";
        return nullptr;
    }

    std::string device_name;
    WinAdapterInfo info;
    if (win_resolve_adapter(iface_query, &info)) {
        device_name = info.npcap_name;
    } else if (iface_query && strncmp(iface_query, "\\Device\\NPF_", 12) == 0) {
        device_name = iface_query;
    } else {
        if (err_out) *err_out = std::string("Adapter not found: ") + (iface_query ? iface_query : "(null)");
        return nullptr;
    }

    char errbuf[256] = {0};
    pcap_t_raw* raw = p_pcap_open_live(device_name.c_str(), 65536, 1, timeout_ms, errbuf);
    if (!raw) {
        if (err_out) *err_out = errbuf;
        HARPY_LOGE("WinPcap", "pcap_open_live(%s) failed: %s", device_name.c_str(), errbuf);
        return nullptr;
    }

    if (bpf_filter && bpf_filter[0] != '\0' && p_pcap_compile && p_pcap_setfilter) {
        bpf_program_win prog{};
        if (p_pcap_compile(raw, &prog, bpf_filter, 1, 0xFFFFFFFF) == 0) {
            if (p_pcap_setfilter(raw, &prog) < 0 && p_pcap_geterr) {
                HARPY_LOGE("WinPcap", "pcap_setfilter failed: %s", p_pcap_geterr(raw));
            }
            if (p_pcap_freecode) p_pcap_freecode(&prog);
        } else if (p_pcap_geterr) {
            HARPY_LOGE("WinPcap", "pcap_compile('%s') failed: %s", bpf_filter, p_pcap_geterr(raw));
        }
    }

    auto* wrapper = new harpy_pcap_t();
    wrapper->handle = raw;
    return wrapper;
}

bool win_pcap_send(harpy_pcap_t* handle, const uint8_t* packet, int len) {
    if (!handle || !handle->handle || !p_pcap_sendpacket) return false;
    return p_pcap_sendpacket(handle->handle, packet, len) == 0;
}

int win_pcap_next(harpy_pcap_t* handle, const uint8_t** data_out, int* len_out) {
    if (!handle || !handle->handle || !p_pcap_next_ex) return -1;
    struct pcap_pkthdr_win* hdr = nullptr;
    const unsigned char* data = nullptr;
    int ret = p_pcap_next_ex(handle->handle, &hdr, &data);
    if (ret == 1 && hdr && data) {
        *data_out = data;
        *len_out = static_cast<int>(hdr->caplen);
        return 1;
    }
    if (ret == 0) return 0; // Timeout
    return -1;
}

void win_pcap_close(harpy_pcap_t* handle) {
    if (!handle) return;
    if (handle->handle && p_pcap_close) {
        p_pcap_close(handle->handle);
    }
    delete handle;
}

#endif // _WIN32
