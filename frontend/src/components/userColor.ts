/** 사람마다 다른 색 (이름 첫 글자 동그라미) */
const COLORS = ['#e5484d', '#4c9df0', '#30a46c', '#f5a524', '#8e4ec6', '#12a594', '#d6409f']
export const userColor = (id: number) => COLORS[(id - 1) % COLORS.length]
