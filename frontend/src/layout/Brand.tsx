import { createContext, type ReactNode, useLayoutEffect, useRef, useState } from 'react';
import { ArrowRight } from 'lucide-react';
import labs from '../../../docs/branding/logos/labs.svg?raw';
import wordmark from '../../../docs/branding/logos/logo-on-dark.svg?raw';
import symbol from '../../../docs/branding/logos/symbol-on-dark.svg';
import { doorToBays, duration, makeRenderer, night } from '../../../docs/branding/motion/frames.mjs';
import { cn } from '@/lib/utils';

const logo = 'data:image/svg+xml,' + encodeURIComponent(wordmark);
const render = makeRenderer(labs, wordmark);
const introKey = 'autark-os.introSeen';
const reducedMotion = '(prefers-reduced-motion: reduce)';

function rememberVisit() {
  try {
    if (localStorage.getItem(introKey)) return false;
    localStorage.setItem(introKey, 'true');
    return true;
  } catch {
    // Do not force a recurring intro if this browser blocks storage.
    return false;
  }
}

export const IntroPlayingContext = createContext(false);

export function FirstVisitIntro({ children }: { children: ReactNode }) {
  const [playing, setPlaying] = useState(false);
  useLayoutEffect(() => {
    if (rememberVisit() && !window.matchMedia(reducedMotion).matches) setPlaying(true);
  }, []);

  return (
    <IntroPlayingContext.Provider value={playing}>
      {children}
      {playing && <Intro onFinish={() => setPlaying(false)} />}
    </IntroPlayingContext.Provider>
  );
}

export function AutarkLogo({ compact = false, className }: { compact?: boolean; className?: string }) {
  const [playing, setPlaying] = useState(false);
  return (
    <>
      <button type="button" aria-label="Replay Autark-OS intro" title="Replay Autark-OS intro"
        className={cn('flex shrink-0 items-center justify-center rounded-lg focus-visible:outline-2 focus-visible:outline-cyan-300', className)}
        onClick={() => setPlaying(true)}>
        <img alt="Autark-OS" className="h-full max-w-full object-contain" width={compact ? 96 : 509} height={96}
          src={compact ? symbol : logo} />
      </button>
      {playing && <Intro onFinish={() => setPlaying(false)} />}
    </>
  );
}

function Intro({ onFinish }: { onFinish: () => void }) {
  const overlay = useRef<HTMLDialogElement>(null);
  const artwork = useRef<SVGSVGElement>(null);

  useLayoutEffect(() => {
    const dialog = overlay.current!;
    const svg = artwork.current!;
    const motion = window.matchMedia(reducedMotion);
    const finish = () => dialog.close();
    dialog.showModal();

    const start = performance.now() + 300;
    const end = duration(doorToBays);
    let frame = 0;
    let previous = -1;
    function paint(now: number) {
      const elapsed = Math.max(0, now - start);
      if (elapsed >= end + 450) return finish();
      // Only the two bundled, outlined SVGs above supply markup to the renderer.
      const pose = Math.min(elapsed, end);
      if (previous !== pose) svg.innerHTML = render(doorToBays, pose);
      previous = pose;
      if (elapsed > end + 200) dialog.style.opacity = String((end + 450 - elapsed) / 250);
      frame = requestAnimationFrame(paint);
    }
    paint(performance.now());
    const timeout = window.setTimeout(finish, end + 1000);
    motion.addEventListener('change', finish);
    return () => {
      window.clearTimeout(timeout);
      cancelAnimationFrame(frame);
      motion.removeEventListener('change', finish);
      dialog.close();
    };
  }, []);

  return (
    <dialog ref={overlay} aria-label="Welcome to Autark-OS" style={{ background: night }}
      className="fixed inset-0 m-0 h-full max-h-none w-full max-w-none overflow-hidden border-0 p-0 text-white backdrop:bg-transparent open:grid open:place-items-center"
      onClose={event => { if (!event.currentTarget.open) onFinish(); }}
      onClick={event => event.currentTarget.close()}>
      <svg ref={artwork} aria-hidden="true" viewBox="0 0 960 540" className="w-[min(100vw,150dvh,68rem)]" />
      <button type="button" className="absolute right-[5vw] bottom-[max(4svh,1.5rem)] inline-flex items-center gap-2 rounded-full border border-white/25 px-4 py-2.5 text-sm font-semibold hover:border-amber-400 focus-visible:outline-cyan-300">
        Skip intro <ArrowRight className="size-4" />
      </button>
    </dialog>
  );
}
