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
    // On mobile, stay centered behind the text
    visualContainer.style.left = `50%`;
  } else {
    // On desktop, stays firmly on the right side: left: 70% -> left: 80%
    const containerLeft = 70 + (progress * 10);
    visualContainer.style.left = `${containerLeft}%`;
  }
  
  // Phone Rotation
  // 0% -> 30%: Tilts back
  // 30% -> 100%: Keeps tilting slightly
  const rX = 10 + progress * 50; 
  const rY = -15 + progress * 20;
  const rZ = 5 - progress * 10;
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
  
  // Neon Tree Scale Up & Road Morph (Starts at 20%, peaks at 100%)
  if (treeElement && roadElement) {
    const treeProgress = Math.max(0, (progress - 0.2) * 1.25);
    
    // Make them turn MASSIVE as we go down
    const s = 0.6 + (treeProgress * 12); 
    treeElement.style.transform = `translateX(-50%) scale(${s})`;
    roadElement.style.transform = `translateX(-50%) scale(${s})`;
    
    // Crossfade Tree to Road when nearing bottom
    if (progress < 0.8) {
      treeElement.style.opacity = progress > 0.05 ? Math.min(progress * 3, 1) : 0;
      roadElement.style.opacity = 0;
    } else {
      const morphProgress = Math.min(1, Math.max(0, (progress - 0.8) * 10)); // 0.8 to 0.9
      treeElement.style.opacity = 1 - morphProgress;
      roadElement.style.opacity = morphProgress;
    }
  }
}

// Init
updateTimeline();
