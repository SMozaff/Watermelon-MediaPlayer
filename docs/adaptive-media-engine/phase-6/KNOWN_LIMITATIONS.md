# Phase 6 Known Limitations

- Rust Native remains experimental and default-off; availability depends on owner-controlled gate and native ABI/library presence.
- AUTO does not claim Rust performance superiority; Android is preferred when compatible by stability policy.
- Native compression still cannot satisfy requests requiring downscaling; those are rejected as unsupported by Rust engine capability checks.
- Capability probing is lightweight and may return unknown for some sources; unknown does not mean supported.
- Fallback is limited to one alternate attempt and only for eligible failure categories.
- No formal validation evidence was produced in this change set.
- Existing project docs outside Phase 6 may still contain historical status text; Phase 6 docs/roadmap were updated for this phase.
