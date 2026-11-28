.text
.global _start
.type _start,%function
_start:
    ldr x0, [sp]
    add x1, sp, #8
    bl probe_main
    mov x8, 94
    svc #0
.size _start, .-_start
