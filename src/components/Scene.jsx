import React, { Suspense, useEffect, useMemo, useRef } from 'react';
import * as THREE from 'three';
import { Canvas, useFrame } from '@react-three/fiber';
import { ScrollControls, PerspectiveCamera } from '@react-three/drei';
import { useStore } from '../store/useStore';
import AnamorphicCam, { PAGES_PER_SEGMENT } from './AnamorphicCam';

// Upper bound on the scroll element's height; see `pages` in the Scene component.
const MAX_SCROLL_PX = 8_000_000;
import TheaterPainting, { bgSweepLevel } from './TheaterPainting';
import TexturePreloader from './TexturePreloader';
import { CAMERA_FOV_DEG } from '../sceneConstants';

// Drives the whole-site background from black to white as a light-background
// (paper) piece coalesces, and back as it leaves. Rather than a uniform level,
// it's a SCREEN-SPACE wipe: white grows across the frame behind a torn moving
// boundary (uLevel), black ahead of it. The void itself lightens — no bounded
// plane, so no rectangle — and the moving edge is where the shards sweep past,
// so it reads as shard-revealed rather than a fade. Dark pieces report 0, so
// the frame stays fully black for them.
const bgWipeVS = `
varying vec2 vUv;
void main() { vUv = uv; gl_Position = vec4(position.xy * 2.0, 0.0, 1.0); }
`;
const bgWipeFS = `
precision highp float;
uniform float uLevel;
varying vec2 vUv;
float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise(vec2 p){
  vec2 i = floor(p), f = fract(p); vec2 u = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i+vec2(1,0)), u.x),
             mix(hash(i+vec2(0,1)), hash(i+vec2(1,1)), u.x), u.y);
}
void main(){
  // White where the wipe has passed (vUv.x < edge), black ahead; torn edge
  // so the boundary reads as ripped paper, not a razor line. uLevel 0 = all
  // black, 1 = all white. The edge travels from -0.08 to 1.08, not 0 to 1: with
  // uLevel = 0 at x = 0 the smoothstep sits half-way through its band, which
  // left a torn white strip down the left side of every dark painting.
  float torn = (noise(vUv * 7.0) - 0.5) * 0.05 + (noise(vUv * 23.0) - 0.5) * 0.02;
  float edge = mix(-0.08, 1.08, uLevel);
  float g = 1.0 - smoothstep(edge - 0.02, edge + 0.02, vUv.x + torn);
  gl_FragColor = vec4(vec3(g), 1.0);
}
`;
function BackgroundSweep() {
  // Built imperatively (not via JSX <shaderMaterial uniforms={...}>) for the
  // same reason TheaterPainting's flat materials are: a plain uniforms object
  // literal in JSX has no .set()/.copy(), so react-three-fiber's applyProps
  // falls through to `currentInstance.uniforms = value` on every re-render —
  // wholesale REPLACING the uniforms object, including whatever this
  // component's own useFrame just wrote into it. Scene re-renders whenever
  // currentSegmentIndex changes (each segment boundary crossed while
  // scrolling) plus on graph/cluster updates — a uniforms literal would be
  // stomped back to its initial 0 on every one of those. A stable,
  // useMemo'd material sidesteps prop-diffing entirely: the mutation below
  // is the only thing that ever touches uLevel.
  const material = useMemo(() => new THREE.ShaderMaterial({
    vertexShader: bgWipeVS,
    fragmentShader: bgWipeFS,
    uniforms: { uLevel: { value: 0 } },
    depthTest: false,
    depthWrite: false,
  }), []);
  useEffect(() => () => material.dispose(), [material]);
  useFrame(() => { material.uniforms.uLevel.value = bgSweepLevel(); });
  return (
    <mesh frustumCulled={false} renderOrder={-1000} material={material}>
      <planeGeometry args={[1, 1]} />
    </mesh>
  );
}

export default function Scene() {
  const activeClusters = useStore(state => state.activeClusters);
  const setGraph = useStore(state => state.setGraph);
  const setStartNode = useStore(state => state.setStartNode);
  const setLoadError = useStore(state => state.setLoadError);
  const setMeta = useStore(state => state.setMeta);
  const setBandOverrides = useStore(state => state.setBandOverrides);
  const nodeCount = useStore(state => state.nodes.length);

  // Hand-authored, per-painting depth-band visibility, edited via /admin's
  // band editor. Same best-effort fetch pattern as meta.json above — a
  // missing/malformed file just means every painting renders its full,
  // un-curated band set (TheaterPainting.jsx's applyHiddenBands() is a
  // no-op with no override present).
  useEffect(() => {
    let cancelled = false;
    fetch('/band-overrides.json')
      .then(r => (r.ok ? r.json() : {}))
      .catch(() => ({}))
      .then(overrides => { if (!cancelled) setBandOverrides(overrides); });
    return () => { cancelled = true; };
  }, [setBandOverrides]);

  // A window resize changes computeFitScale's result (see useStore.jsx),
  // which the already-built activeClusters/segments chain baked in at
  // build time — so without this, a resize (or device rotation) leaves
  // the camera's dive path and the paintings' world positions pointing at
  // where they USED to belong instead of where TheaterPainting's own live
  // fitScale actually draws them. Debounced since 'resize' fires
  // continuously during a drag-resize and recomputing the whole chain on
  // every single event would be wasted work.
  useEffect(() => {
    let t = null;
    // Only rebuild for a change that alters the fit: a different width, or a
    // height change big enough to be a rotation or window resize. Mobile
    // browsers fire 'resize' for every address-bar collapse (a few percent of
    // the height), and rebuilding then rewrites the camera path mid-scroll.
    let last = { w: window.innerWidth, h: window.innerHeight };
    const onResize = () => {
      clearTimeout(t);
      t = setTimeout(() => {
        const w = window.innerWidth, h = window.innerHeight;
        if (w === last.w && Math.abs(h - last.h) < last.h * 0.15) return;
        last = { w, h };
        useStore.getState().recomputePlacements();
      }, 200);
    };
    window.addEventListener('resize', onResize);
    return () => {
      window.removeEventListener('resize', onResize);
      clearTimeout(t);
    };
  }, []);

  // Primary path: the walker reads /data/theater/_manifest.json for the list
  // of baked paintings, plus /data/theater/graph.theater.json — the
  // pareidolia hinge graph (schemaVersion 5) whose edges carry the shared
  // patch (s_uv/t_uv) each transition pivots on and whose nodes carry the
  // painting dimensions the walker needs to align those patches in world
  // space. Missing graph → nodes only, no edges (random walk, centered
  // approach). Fallback: if the theater bake hasn't run at all, load
  // /graph.json — the legacy graph — so the gallery degrades to flat
  // textured planes instead of going pitch-black.
  useEffect(() => {
    let cancelled = false;
    // Visibility is metadata, not destruction of source files or bake outputs.
    // Refuse to expose artwork whose visibility could not be verified.
    const metadata = fetch('/meta.json').then(r => {
      if (!r.ok) throw new Error('Painting visibility metadata unavailable');
      return r.json();
    }).then(meta => {
      if (!meta || typeof meta !== 'object' || Array.isArray(meta)) throw new Error('Invalid painting metadata');
      if (!cancelled) setMeta(meta);
      return meta;
    });
    const loadFromTheater = Promise.all([
      fetch('/data/theater/_manifest.json')
        .then(r => (r.ok ? r.json() : []))
        .catch(() => []),
      fetch('/data/theater/graph.theater.json')
        .then(r => (r.ok ? r.json() : null))
        .catch(() => null),
    ])
      .then(([manifest, hingeGraph]) => {
        if (!Array.isArray(manifest) || manifest.length === 0) return null;
        const dims = new Map(
          (hingeGraph?.nodes || []).map(n => [n.id, n]));
        const nodes = manifest.map(id => ({
          id,
          image: "/data/theater/" + encodeURIComponent(id) + ".painting.webp",
          title: id,
          theater: true,
          width: dims.get(id)?.width,
          height: dims.get(id)?.height,
        }));
        const ids = new Set(manifest);
        const edges = (hingeGraph?.edges || []).filter(
          e => ids.has(e.source) && ids.has(e.target));
        return { nodes, edges };
      })
      .catch(() => null);

    // Probe that a fallback node's image actually exists before walking to
    // it — a stale graph.json entry would otherwise mount as an invisible
    // plane (TextureLoader error is swallowed) and leave a black segment.
    const imageExists = (url) => new Promise(resolve => {
      const img = new Image();
      img.onload = () => resolve(true);
      img.onerror = () => resolve(false);
      img.src = url;
    });
    const loadFromGraph = () => fetch('/graph.json')
      .then(r => (r.ok ? r.json() : null))
      .then(async g => {
        if (!g || !Array.isArray(g.nodes) || g.nodes.length === 0) return null;
        const candidates = g.nodes
          .filter(n => typeof n.image === 'string' && n.image)
          .map(n => ({ ...n, image: "/assets/" + encodeURIComponent(n.image), theater: false }));
        const ok = await Promise.all(candidates.map(n => imageExists(n.image)));
        const nodes = candidates.filter((_, i) => ok[i]);
        if (nodes.length === 0) return null;
        const ids = new Set(nodes.map(n => n.id));
        const edges = (Array.isArray(g.edges) ? g.edges : [])
          .filter(e => ids.has(e.source) && ids.has(e.target));
        return { nodes, edges };
      })
      .catch(() => null);

    // Pick a random starting painting so every visit begins somewhere
    // different — the corpus is small enough that a deterministic
    // nodes[0] made repeat visits feel like a fixed lobby.
    const pickStart = (nodes) => nodes[Math.floor(Math.random() * nodes.length)].id;

    // Both graph paths use exactly the same visibility rule, including their edges.
    const install = (graph, schemaVersion, meta) => {
      const nodes = graph.nodes.filter(node => meta[node.id]?.disabled !== true);
      if (nodes.length === 0) {
        setLoadError('No enabled paintings are available.');
        return;
      }
      const ids = new Set(nodes.map(node => node.id));
      setGraph({ schemaVersion, nodes, edges: graph.edges.filter(edge => ids.has(edge.source) && ids.has(edge.target)) });
      setStartNode(pickStart(nodes));
    };
    Promise.all([loadFromTheater, metadata])
      .then(([theater, meta]) => {
        if (cancelled) return;
        if (theater && theater.nodes.length > 0) {
          install(theater, 5, meta);
          return;
        }
        console.warn("[Scene] theater manifest missing/empty; falling back to graph.json.");
        return loadFromGraph().then(g => {
          if (cancelled) return;
          if (!g) {
            // Total data loss: neither source produced any nodes. Record
            // it in the store so the UI (Overlay) can show something
            // instead of a silent, permanently black screen — nodes/edges
            // stay at their empty defaults forever otherwise.
            console.error("[Scene] No theater bake and no graph.json — gallery cannot render.");
            setLoadError("Unable to load gallery — please refresh.");
            return;
          }
          install(g, 2, meta);
        });
      }).catch(() => {
        if (!cancelled) setLoadError('Unable to verify painting visibility — please refresh.');
      });

    return () => { cancelled = true; };
  }, [setGraph, setStartNode, setLoadError, setMeta]);

  const currentSegmentIndex = useStore(state => state.currentSegmentIndex);

  // <ScrollControls pages> sets the hard ceiling on how much of the
  // gallery a single full scroll can ever reach (see AnamorphicCam's
  // totalProgress = scroll.offset * pages / PAGES_PER_SEGMENT, clamped
  // at segments.length). It must scale with the actual corpus size, not
  // sit at a fixed constant — a fixed 250 pages / 10 pages-per-segment
  // caps a full scroll at exactly 25 segments no matter how large the
  // baked graph is, leaving anything beyond that permanently
  // unreachable. Three full "coverage passes" worth of segments gives
  // the random walk very good odds of visiting close to the full corpus
  // in one scroll. Falls back to the old constant until nodeCount is
  // known (0 before the graph loads); once it is, drei's ScrollControls
  // is remounted (via `key`) so it picks up the new `pages` prop.
  // The scroll height is pages x viewport height. Browsers silently clamp an
  // element's height (about 17.9 M px in Firefox, 33 M px in Chrome), after
  // which the segments past that point are unreachable and the page-to-segment
  // mapping drifts. Cap at MAX_SCROLL_PX, measured once from the viewport at
  // mount so a mobile address bar changing the height cannot remount the scroll.
  const viewportHeight = useRef(
    typeof window === 'undefined' ? 800 : Math.max(320, window.innerHeight || 800),
  ).current;
  const maxPages = Math.floor(MAX_SCROLL_PX / viewportHeight);
  const pages = nodeCount > 0
    ? Math.min(maxPages, Math.max(250, nodeCount * PAGES_PER_SEGMENT * 3))
    : 250;

  return (
   <>
    <TexturePreloader />
    <Canvas
      gl={{ antialias: true, alpha: true }}
      dpr={[1, 2]}
    >
      <color attach="background" args={['#000000']} />
      <BackgroundSweep />

      <PerspectiveCamera makeDefault position={[0, 0, 0]} fov={CAMERA_FOV_DEG} near={0.01} />

      {/* No lights: every material in the scene is an unlit ShaderMaterial
          or MeshBasicMaterial. */}

      {/* pages scales with the corpus (see `pages` above) so a full
          scroll can reach close to the whole graph, at PAGES_PER_SEGMENT
          pages per segment (see AnamorphicCam). Long per-segment scroll:
          deliberate scrub + load head-room. Keyed on `pages` so drei's
          ScrollControls remounts and picks up the real value once the
          graph has loaded, instead of staying pinned to the initial
          fallback. */}
      <ScrollControls key={pages} pages={pages} damping={0.12}>
        <AnamorphicCam />
        <Suspense fallback={null}>
            <group>
                {/* Only three paintings are ever mounted: the one we're
                    on (currentSegmentIndex), the one we're headed
                    toward (+1), and the one we just left (−1). The −1
                    slot is fully invisible for the whole time it's
                    mounted during the active segment (fade=0,
                    wipeReveal=0) — it's not there to save draw calls,
                    it's backward-scroll insurance: keeping it mounted
                    (and its texture warm) means scrolling back up
                    re-reveals it instantly instead of popping in from a
                    cold mount. Neighbours just outside this window are
                    warmed by <TexturePreloader/> so the handoff hits
                    cache, not a cold fetch. */}
                {activeClusters
                    .map((cluster, index) => ({ ...cluster, index }))
                    .filter(c => c.index >= currentSegmentIndex - 1 && c.index <= currentSegmentIndex + 1)
                    .map((cluster) => (
                        <TheaterPainting
                            key={`${cluster.id}-${cluster.index}`}
                            id={cluster.id}
                            image={cluster.image}
                            position={cluster.position || cluster.worldPos || [0, 0, 0]}
                            rotation={cluster.rotation || cluster.rotSway || [0, 0, 0]}
                            mySegmentIndex={cluster.index}
                        />
                    ))
                }
            </group>
        </Suspense>
      </ScrollControls>
    </Canvas>
   </>
  );
}
