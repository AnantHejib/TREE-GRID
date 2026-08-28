// Kinetics TreeGrid — Website JS

// Smooth-scroll for nav links
document.querySelectorAll('a[href^="#"]').forEach(a => {
  a.addEventListener('click', e => {
    const target = document.querySelector(a.getAttribute('href'));
    if (target) {
      e.preventDefault();
      target.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  });
});

// Fade-in sections on scroll
const observer = new IntersectionObserver((entries) => {
  entries.forEach(entry => {
    if (entry.isIntersecting) {
      entry.target.classList.add('visible');
      observer.unobserve(entry.target);
    }
  });
}, { threshold: 0.1 });

document.querySelectorAll('.feature-card, .pipeline-step, .install-card').forEach(el => {
  el.style.opacity = '0';
  el.style.transform = 'translateY(16px)';
  el.style.transition = 'opacity .4s ease, transform .4s ease';
  observer.observe(el);
});

document.addEventListener('DOMContentLoaded', () => {
  // Re-observe after styles applied
  setTimeout(() => {
    document.querySelectorAll('.feature-card, .pipeline-step, .install-card').forEach(el => {
      observer.observe(el);
    });
  }, 100);
});

// Mark elements visible
const style = document.createElement('style');
style.textContent = '.visible { opacity: 1 !important; transform: none !important; }';
document.head.appendChild(style);

// ── 3D Full-Page Scroll Timeline ──
const visualContainer = document.getElementById('hero-visual');
const phoneElement = document.getElementById('phone-element');
const cameraHud = document.getElementById('camera-hud');
const treeElement = document.getElementById('parallax-tree');
const roadElement = document.getElementById('parallax-road');
let ticking = false;

// ── Theme Toggle ──
const themeToggle = document.getElementById('theme-toggle');
if (themeToggle) {
  const currentTheme = localStorage.getItem('theme');
  if (currentTheme === 'light') {
    document.body.classList.add('light-theme');
    themeToggle.textContent = '🌙';
  }
  themeToggle.addEventListener('click', (e) => {
    e.preventDefault();
    document.body.classList.toggle('light-theme');
    const isLight = document.body.classList.contains('light-theme');
    themeToggle.textContent = isLight ? '🌙' : '☀️';
    localStorage.setItem('theme', isLight ? 'light' : 'dark');
  });
}

window.addEventListener('scroll', () => {
  if (!ticking) {
    window.requestAnimationFrame(() => {
      updateTimeline();
      ticking = false;
    });
    ticking = true;
  }
});

function updateTimeline() {
  if (!visualContainer) return;
  
  // Calculate total scroll progress (0.0 to 1.0)
  const maxScroll = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
  const progress = Math.max(0, Math.min(window.scrollY / maxScroll, 1));
  
  // The visual container placement
  const isMobile = window.innerWidth <= 768;
  if (isMobile) {
    visualContainer.style.left = `50%`;
  } else {
    // Phone sweeps dynamically across the screen
    const driftX = Math.sin(progress * Math.PI * 2) * 10; 
    const containerLeft = 75 + driftX;
    visualContainer.style.left = `${containerLeft}%`;
  }
  
  // Phone Rotation: Free floating 3D effect!
  const rX = 10 + progress * 50 + Math.sin(progress * Math.PI * 4) * 15; 
  const rY = -15 + progress * 20 + Math.cos(progress * Math.PI * 3) * 20;
  const rZ = 5 - progress * 10 + Math.sin(progress * Math.PI * 2) * 5;
  phoneElement.style.transform = `rotateX(${rX}deg) rotateY(${rY}deg) rotateZ(${rZ}deg)`;
  
  // HUD Fade out (Starts at 30%, gone by 60%)
  const hudOpacity = progress < 0.3 ? 1 : Math.max(0, 1 - ((progress - 0.3) * 3.33));
  if (cameraHud) {
    cameraHud.style.opacity = hudOpacity;
  }
  
  // Phone Frame Dissolve (Starts at 50%, gone by 80%)
  const phoneBg = document.getElementById('phone-bg');
  const frameOpacity = progress < 0.5 ? 1 : Math.max(0, 1 - ((progress - 0.5) * 3.33));
  if (phoneBg) {
    phoneBg.style.opacity = frameOpacity;
  }
  
  // VR to Reality Morph (Starts at 20%, peaks at 100%)
  if (treeElement && roadElement) {
    const treeProgress = Math.max(0, (progress - 0.2) * 1.25);
    const s = 0.6 + (treeProgress * 12); 
    treeElement.style.transform = `translateX(-50%) scale(${s})`;
    roadElement.style.transform = `translateX(-50%) scale(${s})`;
    
    const vrLayer = document.getElementById('vr-layer');
    const realityLayer = document.getElementById('reality-layer');
    
    // Phase 1: VR Tree (0 to 0.6)
    // Phase 2: VR Tree -> VR ZigZag Road (0.6 to 0.8)
    // Phase 3: VR ZigZag Road -> Reality Road (0.8 to 1.0)
    if (progress < 0.6) {
      treeElement.style.opacity = progress > 0.05 ? Math.min(progress * 3, 1) : 0;
      roadElement.style.opacity = 0;
      if (vrLayer) vrLayer.style.opacity = 1;
      if (realityLayer) realityLayer.style.opacity = 0;
    } else if (progress < 0.8) {
      const morphProgress = (progress - 0.6) / 0.2; // 0 to 1
      treeElement.style.opacity = 1 - morphProgress;
      roadElement.style.opacity = morphProgress;
      if (vrLayer) vrLayer.style.opacity = 1;
      if (realityLayer) realityLayer.style.opacity = 0;
    } else {
      treeElement.style.opacity = 0;
      roadElement.style.opacity = 1;
      const realityProgress = (progress - 0.8) / 0.2; // 0 to 1
      if (vrLayer) vrLayer.style.opacity = 1 - realityProgress;
      if (realityLayer) realityLayer.style.opacity = realityProgress;
    }
  }
}

// Init
updateTimeline();
