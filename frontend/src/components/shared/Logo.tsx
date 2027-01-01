export function Logo() {
  return (
    <span className="flex items-center gap-3 max-[22.5rem]:gap-1.5">
      <svg viewBox="0 0 81 92" className="h-9 w-8 shrink-0" aria-hidden="true">
        <path
          className="fill-primary"
          d="M0 20 45 0h12c14 0 23.5 11.5 23.5 27 0 17.5-10.5 30-26.5 37l-25.5 11V43.5L48 35.3c3.8-1.7 5.6-4.8 5.5-8.3-1.5-1.8-4-1.7-6.5-.6L0 46.5z"
        />
        <path className="fill-brand-foot" d="M0 55l22.8-11v39L0 92z" />
      </svg>
      <span className="text-[1.4375rem] leading-none font-bold tracking-[-0.045em]">PayEngine</span>
    </span>
  );
}
