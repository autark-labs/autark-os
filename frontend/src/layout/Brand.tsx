import { useLayoutEffect, useRef, useState } from 'react';
import labs from '../../../docs/branding/logos/labs.svg?raw';
import wordmark from '../../../docs/branding/logos/logo-on-dark.svg?raw';
import symbol from '../../../docs/branding/logos/symbol-on-dark.svg';
import { doorToBays, duration, makeRenderer } from '../../../docs/branding/motion/frames.mjs';
import { cn } from '@/lib/utils';

const logo = 'data:image/svg+xml,' + encodeURIComponent(wordmark);
const render = makeRenderer(labs, wordmark, { inline: true });
const introKey = 'autark-os.introSeen';
const reducedMotion = '(prefers-reduced-motion: reduce)';

function rememberVisit() {
  try {
    if (localStorage.getItem(introKey)) return false;
    localStorage.setItem(introKey, 'true');
    return true;
  } catch {
    // Avoid recurring autoplay when the browser blocks storage.
    return false;
  }
}

export function AutarkLogo({ compact = false, className }: { compact?: boolean; className?: string }) {
  const artwork = useRef<SVGSVGElement>(null);
  const [start, setStart] = useState<number | null>(null);

  useLayoutEffect(() => {
    if (rememberVisit() && !window.matchMedia(reducedMotion).matches) setStart(performance.now());
  }, []);

  useLayoutEffect(() => {
    const svg = artwork.current;
    if (!svg || start === null) return;

    const motion = window.matchMedia(reducedMotion);
    const end = duration(doorToBays, !compact);
    const finish = () => setStart(null);
    let frame = 0;
    const paint = (now: number) => {
      const elapsed = Math.max(0, now - start - 300);
      if (elapsed >= end) return finish();
      // Only the bundled brand SVGs supply markup to the renderer.
      svg.innerHTML = render(doorToBays, elapsed, !compact);
      frame = requestAnimationFrame(paint);
    };
    paint(performance.now());
    motion.addEventListener('change', finish);
    return () => {
      cancelAnimationFrame(frame);
      motion.removeEventListener('change', finish);
    };
  }, [compact, start]);

  return (
    <button type="button" aria-label="Replay Autark-OS intro" title="Replay Autark-OS intro"
      className={cn('flex shrink-0 items-center justify-center rounded-lg focus-visible:outline-2 focus-visible:outline-cyan-300', className)}
      onClick={() => setStart(performance.now())}>
      {start === null ? (
        <img alt="Autark-OS" className="size-full object-contain" src={compact ? symbol : logo} />
      ) : (
        <svg ref={artwork} aria-hidden="true" className="size-full" viewBox={compact ? '0 0 96 96' : '0 0 509 96'} />
      )}
    </button>
  );
}
