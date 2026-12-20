; Schedule public stats for the ordinary Tab row's own UUID. Leave the
; historical-name path, chat admission and the independent tag/Ping caches
; with their original callers.
%ifdef ADNIN_COMPAT_PROFILE
%define TAB_STATS_AGE 0x9bc40
%define TAB_STATS_TAG_AGE 0x9bf50
%define TAB_STATS_PING_AGE 0x9c080
%define TAB_STATS_PENDING 0x17f3c0
%define TAB_STATS_JOBS 0x17f2c8
%else
%define TAB_STATS_AGE 0x99ad0
%define TAB_STATS_TAG_AGE 0x99de0
%define TAB_STATS_PING_AGE 0x99f10
%define TAB_STATS_PENDING 0x1a7440
%define TAB_STATS_JOBS 0x1a7348
%endif

%define TAB_STATS_EPOCH (ADNIN_STATE_RVA+256)
%define TAB_STATS_ACTIVE (TAB_STATS_EPOCH+8)
%define TAB_STATS_SLOTS (ADNIN_STATE_RVA+320)
%define TAB_STATS_SLOT_COUNT 512

db 'ADNTST01'
dd tab_stats_read-$$, tab_stats_read_end-$$, tab_stats_read_unwind-$$
dd tab_stats_queue-$$, tab_stats_queue_end-$$, tab_stats_queue_unwind-$$
dd tab_stats_age-$$, tab_stats_age_end-$$, tab_stats_leaf_unwind-$$
dd tab_stats_tag_age-$$, tab_stats_tag_age_end-$$, tab_stats_leaf_unwind-$$
dd tab_stats_ping_age-$$, tab_stats_ping_age_end-$$, tab_stats_leaf_unwind-$$

; RCX: actual GameProfile UUID string, RDX: original cache output object.
; BL is the original chat-name admission result. Normal requests from that
; path already use the existing cache age checks.
tab_stats_read:
    sub rsp, 0x38
.prolog:
    mov [rsp+0x20], rcx
    mov [rsp+0x28], rdx
    cmp byte [rel $$-CODE_RVA+OVERLAY_ELIGIBLE_RVA], 0
    je .read
    cmp byte [rel $$-CODE_RVA+API_PROXY_RVA], 0
    jne .provider
    cmp qword [rel $$-CODE_RVA+API_KEY_LENGTH_RVA], 0
    je .read
.provider:
    cmp qword [rcx+16], 36
    jne .read
    cmp qword [rcx+24], 36
    jb .read
    mov rax, [rcx]
    test rax, rax
    jz .read
    cmp byte [rax+14], '4'
    jne .read
    test bl, bl
    jz .queue
    ; For already-admitted rows, only opt in while the match is active.
    cmp dword [rel $$-CODE_RVA+TAB_STATS_ACTIVE], 0
    je .read
.queue:
    call tab_stats_queue
.read:
    mov rcx, [rsp+0x20]
    mov rdx, [rsp+0x28]
    add rsp, 0x38
    jmp IMAGE_BASE+NATIVE_STATS_GET
tab_stats_read_end:
align 4, db 0
tab_stats_read_unwind: db 1, tab_stats_read.prolog-tab_stats_read, 1, 0
    db tab_stats_read.prolog-tab_stats_read, 0x62
    dw 0

; Same lock, queue and unwind cleanup as the existing UUID-only adapter. The
; queue's three age calls use this return address to opt into the Tab policy.
tab_stats_queue:
    push rbx
.p1:
    sub rsp, 0x30
.prolog:
    mov rbx, rcx
    mov dword [rsp+0x20], 0
    lea rcx, [rel $$-CODE_RVA+REPLAY_STATS_MUTEX]
    call [rel $$-CODE_RVA+REPLAY_MTX_LOCK_IAT]
    test eax, eax
    jnz .done
    mov dword [rsp+0x20], 1
    mov rcx, rbx
    call IMAGE_BASE+REPLAY_STATS_ENQUEUE
.queued:
    mov dword [rsp+0x20], 0
    lea rcx, [rel $$-CODE_RVA+REPLAY_STATS_MUTEX]
    call [rel $$-CODE_RVA+REPLAY_MTX_UNLOCK_IAT]
.done:
    add rsp, 0x30
    pop rbx
    ret
tab_stats_queue_end:
align 4, db 0
tab_stats_queue_unwind:
    db 0x11, tab_stats_queue.prolog-tab_stats_queue, 2, 0
    db tab_stats_queue.prolog-tab_stats_queue, 0x52
    db tab_stats_queue.p1-tab_stats_queue, 0x30
    dd CODE_RVA+replay_stats_cleanup-$$

; Queue's original frame has its return address at RBP+0x48 and caller RBX
; at RBP+0x38. The bridge pins the native prologue and body before using them.
; RCX/RDX remain the normalized key and tick passed to the original predicate.
tab_stats_age:
    lea rax, [tab_stats_queue.queued]
    cmp [rbp+0x48], rax
    jne .ordinary
    cmp dword [rel $$-CODE_RVA+TAB_STATS_ACTIVE], 0
    je .ordinary
    mov r8, [rel $$-CODE_RVA+TAB_STATS_EPOCH]
    test r8, r8
    jz .ordinary
    mov eax, [rel $$-CODE_RVA+TAB_STATS_PENDING]
    add eax, [rel $$-CODE_RVA+TAB_STATS_JOBS]
    cmp eax, 128
    jae .full
    mov [rsp+8], rcx
    mov [rsp+16], rdx
    mov r10, [rbp+0x38]
    mov r10, [r10]
    mov rax, [r10]
    xor rax, [r10+24]
    imul rax, rax, 0x45d9f3b
    shr rax, 32
    and eax, TAB_STATS_SLOT_COUNT-1
    lea r11, [rel $$-CODE_RVA+TAB_STATS_SLOTS]
    mov r9d, TAB_STATS_SLOT_COUNT
.probe:
    mov ecx, eax
    shl ecx, 6
    cmp [r11+rcx], r8
    jne .claim
    movdqu xmm0, [r10]
    movdqu xmm1, [r11+rcx+8]
    pcmpeqb xmm0, xmm1
    pmovmskb edx, xmm0
    cmp edx, 0xffff
    jne .next
    movdqu xmm0, [r10+16]
    movdqu xmm1, [r11+rcx+24]
    pcmpeqb xmm0, xmm1
    pmovmskb edx, xmm0
    cmp edx, 0xffff
    jne .next
    mov edx, [r10+32]
    cmp [r11+rcx+40], edx
    je .ordinary_probed
.next:
    inc eax
    and eax, TAB_STATS_SLOT_COUNT-1
    dec r9d
    jnz .probe
.ordinary_probed:
    mov rcx, [rsp+8]
    mov rdx, [rsp+16]
    jmp .ordinary
.full:
    xor eax, eax
    ret
.claim:
    movdqu xmm0, [r10]
    movdqu [r11+rcx+8], xmm0
    movdqu xmm0, [r10+16]
    movdqu [r11+rcx+24], xmm0
    mov eax, [r10+32]
    mov [r11+rcx+40], eax
    mov [r11+rcx], r8
    mov eax, 1
    ret
.ordinary:
    jmp IMAGE_BASE+TAB_STATS_AGE
tab_stats_age_end:

%macro TAB_STATS_INDEPENDENT_AGE 2
%1:
    lea rax, [tab_stats_queue.queued]
    cmp [rbp+0x48], rax
    je .tab
    jmp IMAGE_BASE+%2
.tab:
    xor eax, eax
    ret
%{1}_end:
%endmacro
TAB_STATS_INDEPENDENT_AGE tab_stats_tag_age, TAB_STATS_TAG_AGE
TAB_STATS_INDEPENDENT_AGE tab_stats_ping_age, TAB_STATS_PING_AGE

align 4, db 0
tab_stats_leaf_unwind: db 1, 0, 0, 0
