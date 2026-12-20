; The two Tab entry routes share the table renderer below. Replace only the
; backdrop draw; native headers, rows, icons and footer use the saved transform.
db 'ADNTAB01'
dd tab_draw-$$, tab_draw_end-$$, tab_draw_unwind-$$
dd tab_glass-$$, tab_glass_end-$$, tab_glass_unwind-$$
dd tab_call_java-$$, tab_call_java_end-$$, tab_call_java_unwind-$$

tab_draw:
    push rbx
.p1:
    sub rsp, 0x30
.prolog:
    mov rbx, rdx
    call IMAGE_BASE+NATIVE_TAB_DRAW
    mov [rsp+0x20], rax
    mov rcx, rbx
    lea rdx, [tab_end_name]
    lea r8, [tab_end_sig]
    xor r9d, r9d
    call tab_call_java
    mov rax, [rsp+0x20]
    add rsp, 0x30
    pop rbx
    ret
tab_draw_end:

; JNI's original vararg call has x in R9D, then y, right and bottom on
; the caller's stack. Keep the complete original argument frame for fallback.
tab_glass:
    sub rsp, 0x78
.prolog:
    mov [rsp+0x60], rcx
    mov [rsp+0x68], rdx
    mov [rsp+0x70], r8
    mov [rsp+0x40], r9d
    mov eax, [rsp+0xa0]
    mov [rsp+0x48], eax
    mov eax, [rsp+0xa8]
    mov [rsp+0x50], eax
    mov eax, [rsp+0xb0]
    mov [rsp+0x58], eax
    lea rdx, [tab_begin_name]
    lea r8, [tab_begin_sig]
    lea r9, [rsp+0x40]
    call tab_call_java
    cmp eax, 1
    je .done
    mov rcx, [rsp+0x60]
    mov rdx, [rsp+0x68]
    mov r8, [rsp+0x70]
    mov r9d, [rsp+0x40]
    mov eax, [rsp+0x48]
    mov [rsp+0x20], eax
    mov eax, [rsp+0x50]
    mov [rsp+0x28], eax
    mov eax, [rsp+0x58]
    mov [rsp+0x30], eax
    mov eax, [rsp+0xb8]
    mov [rsp+0x38], eax
    call IMAGE_BASE+NATIVE_TAB_RECT
.done:
    add rsp, 0x78
    ret
tab_glass_end:

; Optional Java callback. Cleanup can run even if native code left an
; exception pending. Save and rethrow that exact exception after restoration.
; RCX JNIEnv, RDX name, R8 signature, R9 arguments (zero for the end callback).
tab_call_java:
    push rbx
.p1:
    push rsi
.p2:
    push rdi
.p3:
    sub rsp, 0x40
.prolog:
    xor edi, edi
    mov rbx, rcx
    mov rsi, r9
    test rbx, rbx
    jz .done
    cmp qword [gui_class], 0
    je .done
    mov [rsp+0x20], rdx
    mov [rsp+0x28], r8
    mov qword [rsp+0x30], 0
    mov rax, [rbx]
    call [rax+EXCEPTION_CHECK]
    test al, al
    jz .lookup
    test rsi, rsi
    jnz .done
    mov rcx, rbx
    mov rax, [rbx]
    call [rax+0x78]         ; ExceptionOccurred
    mov [rsp+0x30], rax
    test rax, rax
    jz .done
    mov rcx, rbx
    mov rax, [rbx]
    call [rax+EXCEPTION_CLEAR]
.lookup:
    mov rcx, rbx
    mov rdx, [gui_class]
    mov r8, [rsp+0x20]
    mov r9, [rsp+0x28]
    mov rax, [rbx]
    call [rax+GET_STATIC_METHOD]
    mov [rsp+0x38], rax
    mov rcx, rbx
    mov rax, [rbx]
    call [rax+EXCEPTION_CHECK]
    test al, al
    jnz .clear
    mov r8, [rsp+0x38]
    test r8, r8
    jz .restore
    mov rcx, rbx
    mov rdx, [gui_class]
    mov r9, rsi
    mov rax, [rbx]
    test rsi, rsi
    jz .invoke_end
    call [rax+CALL_STATIC_INT_A]
    mov edi, eax
    jmp .check
.invoke_end:
    call [rax+CALL_STATIC_VOID_A]
.check:
    mov rcx, rbx
    mov rax, [rbx]
    call [rax+EXCEPTION_CHECK]
    test al, al
    jz .restore
.clear:
    mov rcx, rbx
    mov rax, [rbx]
    call [rax+EXCEPTION_CLEAR]
    xor edi, edi
.restore:
    mov rsi, [rsp+0x30]
    test rsi, rsi
    jz .done
    mov rcx, rbx
    mov rdx, rsi
    mov rax, [rbx]
    call [rax+0x68]         ; Throw
    mov rcx, rbx
    mov rdx, rsi
    mov rax, [rbx]
    call [rax+DELETE_LOCAL_REF]
.done:
    mov eax, edi
    add rsp, 0x40
    pop rdi
    pop rsi
    pop rbx
    ret
tab_call_java_end:

tab_begin_name: db 'nativeTabGlassBegin',0
tab_begin_sig: db '(IIII)I',0
tab_end_name: db 'nativeTabGlassEnd',0
tab_end_sig: db '()V',0

align 4, db 0
tab_draw_unwind:
    db 1, tab_draw.prolog-tab_draw, 2, 0
    db tab_draw.prolog-tab_draw, 0x52
    db tab_draw.p1-tab_draw, 0x30
tab_glass_unwind:
    db 1, tab_glass.prolog-tab_glass, 1, 0
    db tab_glass.prolog-tab_glass, 0xe2, 0, 0
tab_call_java_unwind:
    db 1, tab_call_java.prolog-tab_call_java, 4, 0
    db tab_call_java.prolog-tab_call_java, 0x72
    db tab_call_java.p3-tab_call_java, 0x70
    db tab_call_java.p2-tab_call_java, 0x60
    db tab_call_java.p1-tab_call_java, 0x30
